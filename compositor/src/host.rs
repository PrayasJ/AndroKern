// SPDX-License-Identifier: GPL-3.0-or-later
//! What the JNI layer shares with the compositor thread: a command queue, a wake-up eventfd and the statistics.
//! Platform independent so the queue logic is tested on the host.

use std::collections::VecDeque;
use std::io;
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;

use crate::stats::FrameStats;

/// The Android window the compositor draws into (`ANativeWindow`); a unit placeholder off-device.
#[cfg(target_os = "android")]
pub type NativeSurface = ndk::native_window::NativeWindow;
#[cfg(not(target_os = "android"))]
pub type NativeSurface = ();

pub enum Cmd {
    SetSurface {
        window: Option<NativeSurface>,
        width: i32,
        height: i32,
        dpi: i32,
        hz: f32,
    },
    Resize {
        width: i32,
        height: i32,
        dpi: i32,
    },
    Touch {
        action: i32,
        id: i32,
        x: f32,
        y: f32,
        time_ms: u32,
    },
    Key {
        keycode: i32,
        down: bool,
        time_ms: u32,
    },
    /// Display facts besides size and density (rotation, insets, keyboard, window mode, posture).
    SetEnv(crate::inner::EnvUpdate),
    /// Inner window manager action (`inner::ACTION_*`).
    WmAction(i32),
    /// Selects the window manager before any client connects: true = inner, false = nested labwc.
    SetWmInner(bool),
    /// A `chrome.v1` key=value theme for the window chrome (Look Studio); empty text = the built-in look.
    SetChromeTheme(String),
    /// Demo windows with real chrome while no (or one) client window exists.
    ChromePreview(bool),
    PointerMotion {
        x: f32,
        y: f32,
        time_ms: u32,
    },
    PointerButton {
        button: u32,
        down: bool,
        time_ms: u32,
    },
    PointerScroll {
        v120x: i32,
        v120y: i32,
        stop: bool,
        time_ms: u32,
    },
    /// An `InputConnection` edit for the focused text field.
    Ime {
        edit: crate::ime::Edit,
        time_ms: u32,
    },
    /// Android's clipboard text (pushed by the app while the desktop has focus).
    ClipboardAndroid(String),
    /// A guest selection finished reading on a worker thread.
    ClipboardGuest(crate::clipboard::GuestRead),
    Stop,
}

pub struct Shared {
    cmds: Mutex<VecDeque<Cmd>>,
    wake: OwnedFd,
    pub stats: Arc<Mutex<FrameStats>>,
    /// Touch-grab zones published by the inner window manager, read by `nativeGripAt`.
    pub grips: Arc<Mutex<Vec<[i32; 4]>>>,
    pub clients: Arc<AtomicUsize>,
    pub windows: AtomicUsize,
    pub thread: Mutex<Option<JoinHandle<()>>>,
}

/// An eventfd: readable while its counter is non-zero. Used to wake the compositor's poll from other threads.
pub fn new_eventfd() -> io::Result<OwnedFd> {
    // SAFETY: plain syscall; the returned fd is owned by the OwnedFd.
    let fd = unsafe { libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK) };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(unsafe { OwnedFd::from_raw_fd(fd) })
}

pub fn eventfd_signal(fd: RawFd) {
    let one: u64 = 1;
    // SAFETY: writes 8 bytes from a live local. A full counter (EAGAIN) already means "signalled".
    unsafe { libc::write(fd, &one as *const u64 as *const libc::c_void, 8) };
}

pub fn eventfd_drain(fd: RawFd) -> bool {
    let mut v: u64 = 0;
    // SAFETY: reads 8 bytes into a live local.
    unsafe { libc::read(fd, &mut v as *mut u64 as *mut libc::c_void, 8) == 8 }
}

impl Shared {
    pub fn new() -> io::Result<Arc<Shared>> {
        Ok(Arc::new(Shared {
            cmds: Mutex::new(VecDeque::new()),
            wake: new_eventfd()?,
            stats: Arc::new(Mutex::new(FrameStats::new())),
            grips: Arc::new(Mutex::new(Vec::new())),
            clients: Arc::new(AtomicUsize::new(0)),
            windows: AtomicUsize::new(0),
            thread: Mutex::new(None),
        }))
    }

    pub fn wake_fd(&self) -> RawFd {
        self.wake.as_raw_fd()
    }

    /// Queues a command for the compositor thread and wakes it.
    pub fn push(&self, cmd: Cmd) {
        self.cmds
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .push_back(cmd);
        eventfd_signal(self.wake_fd());
    }

    /// Takes everything queued so far, in order, and clears the wake-up.
    pub fn drain(&self) -> Vec<Cmd> {
        eventfd_drain(self.wake_fd());
        self.cmds
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .drain(..)
            .collect()
    }

    pub fn stats_json(&self, now_ns: u64) -> String {
        let s = self.stats.lock().unwrap_or_else(|e| e.into_inner());
        s.json(
            now_ns,
            self.clients.load(Ordering::Relaxed),
            self.windows.load(Ordering::Relaxed),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn poll_readable(fd: RawFd) -> bool {
        let mut p = libc::pollfd {
            fd,
            events: libc::POLLIN,
            revents: 0,
        };
        unsafe { libc::poll(&mut p, 1, 0) == 1 && p.revents & libc::POLLIN != 0 }
    }

    #[test]
    fn push_wakes_and_drain_preserves_order_and_clears_the_wake() {
        let s = Shared::new().unwrap();
        assert!(!poll_readable(s.wake_fd()), "idle: nothing to wake for");
        s.push(Cmd::Resize {
            width: 1,
            height: 2,
            dpi: 3,
        });
        s.push(Cmd::Key {
            keycode: 30,
            down: true,
            time_ms: 5,
        });
        s.push(Cmd::Stop);
        assert!(poll_readable(s.wake_fd()));
        let cmds = s.drain();
        assert_eq!(cmds.len(), 3);
        assert!(matches!(cmds[0], Cmd::Resize { width: 1, .. }));
        assert!(matches!(
            cmds[1],
            Cmd::Key {
                keycode: 30,
                down: true,
                ..
            }
        ));
        assert!(matches!(cmds[2], Cmd::Stop));
        assert!(!poll_readable(s.wake_fd()), "wake cleared after drain");
        assert!(s.drain().is_empty());
    }

    #[test]
    fn stats_json_reads_counters() {
        let s = Shared::new().unwrap();
        s.clients.store(2, Ordering::Relaxed);
        s.windows.store(1, Ordering::Relaxed);
        let j = s.stats_json(0);
        assert!(
            j.contains("\"clients\":2") && j.contains("\"windows\":1"),
            "{j}"
        );
    }
}
