// SPDX-License-Identifier: GPL-3.0-or-later
//! Choreographer on its own thread. `AChoreographer` needs an `ALooper` on the thread that uses it, so a small
//! thread owns one. The compositor asks for a callback by writing to `request_fd` and learns that a vsync happened
//! from `tick_fd` becoming readable; the timestamp (CLOCK_MONOTONIC, ns) is in `ts`. Nothing is posted unless the
//! compositor asked, so while idle there are no vsync callbacks at all.

use std::ffi::c_void;
use std::os::fd::{AsFd, AsRawFd, OwnedFd, RawFd};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::thread::JoinHandle;

use log::{error, info};
use ndk::looper::{FdEvent, ForeignLooper, ThreadLooper};

use crate::host::{eventfd_drain, eventfd_signal, new_eventfd};

struct CbData {
    tick: RawFd,
    ts: Arc<AtomicU64>,
    pending: Arc<AtomicBool>,
}

unsafe extern "C" fn on_frame(frame_time_nanos: i64, data: *mut c_void) {
    // SAFETY: `data` is the CbData the vsync thread leaked for its whole lifetime.
    let cb = &*(data as *const CbData);
    cb.ts
        .store(frame_time_nanos.max(0) as u64, Ordering::Release);
    cb.pending.store(false, Ordering::Release);
    eventfd_signal(cb.tick);
}

pub struct Vsync {
    request: OwnedFd,
    tick: OwnedFd,
    ts: Arc<AtomicU64>,
    stop: Arc<AtomicBool>,
    looper: ForeignLooper,
    thread: Option<JoinHandle<()>>,
}

impl Vsync {
    pub fn spawn() -> Result<Vsync, String> {
        let request = new_eventfd().map_err(|e| format!("eventfd: {e}"))?;
        let tick = new_eventfd().map_err(|e| format!("eventfd: {e}"))?;
        let ts = Arc::new(AtomicU64::new(0));
        let stop = Arc::new(AtomicBool::new(false));
        let (tx, rx) = std::sync::mpsc::channel::<Result<ForeignLooper, String>>();
        let (req_fd, tick_fd) = (request.as_raw_fd(), tick.as_raw_fd());
        let (ts2, stop2) = (ts.clone(), stop.clone());
        let thread = std::thread::Builder::new()
            .name("ak-vsync".into())
            .spawn(move || {
                let looper = ThreadLooper::prepare();
                // SAFETY: ALooper-bound; valid for this thread.
                let choreographer = unsafe { ndk_sys::AChoreographer_getInstance() };
                if choreographer.is_null() {
                    let _ = tx.send(Err("AChoreographer_getInstance returned null".into()));
                    return;
                }
                let cb: &'static CbData = Box::leak(Box::new(CbData {
                    tick: tick_fd,
                    ts: ts2,
                    pending: Arc::new(AtomicBool::new(false)),
                }));
                let cb_ptr = cb as *const CbData as *mut c_void;
                // SAFETY: the request fd outlives the looper registration (owned by `Vsync`, which joins this thread first).
                let req_borrowed = unsafe { std::os::fd::BorrowedFd::borrow_raw(req_fd) };
                let choreo = choreographer as usize;
                let added =
                    looper.add_fd_with_callback(req_borrowed, FdEvent::INPUT, move |_fd, _ev| {
                        eventfd_drain(req_fd);
                        if !cb.pending.swap(true, Ordering::AcqRel) {
                            // SAFETY: called on the looper thread that owns this choreographer.
                            unsafe {
                                ndk_sys::AChoreographer_postFrameCallback64(
                                    choreo as *mut _,
                                    Some(on_frame),
                                    cb_ptr,
                                )
                            };
                        }
                        true
                    });
                if added.is_err() {
                    let _ = tx.send(Err("ALooper_addFd failed".into()));
                    return;
                }
                let _ = tx.send(Ok(looper.as_foreign().clone()));
                while !stop2.load(Ordering::Acquire) {
                    let _ = looper.poll_once();
                }
                let _ = looper.as_foreign().remove_fd(req_borrowed.as_fd());
                info!("vsync thread ended");
            })
            .map_err(|e| format!("spawn vsync: {e}"))?;
        match rx.recv() {
            Ok(Ok(looper)) => Ok(Vsync {
                request,
                tick,
                ts,
                stop,
                looper,
                thread: Some(thread),
            }),
            Ok(Err(e)) => Err(e),
            Err(_) => Err("vsync thread died during start".into()),
        }
    }

    /// Ask for one vsync callback.
    pub fn request(&self) {
        eventfd_signal(self.request.as_raw_fd());
    }

    /// Readable when a vsync has been delivered since the last `take`.
    pub fn tick_fd(&self) -> RawFd {
        self.tick.as_raw_fd()
    }

    /// Consumes a delivered vsync, returning its timestamp.
    pub fn take(&self) -> Option<u64> {
        if eventfd_drain(self.tick.as_raw_fd()) {
            Some(self.ts.load(Ordering::Acquire))
        } else {
            None
        }
    }
}

impl Drop for Vsync {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
        self.looper.wake();
        if let Some(t) = self.thread.take() {
            if t.join().is_err() {
                error!("vsync thread panicked");
            }
        }
    }
}
