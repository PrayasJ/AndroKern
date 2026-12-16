// SPDX-License-Identifier: GPL-3.0-or-later
//! The compositor thread: one `poll(2)` over the Wayland display, the listening socket, the command wake-up and the
//! vsync tick. It sleeps indefinitely when nothing is pending (no timers, no polling), renders only on a vsync after
//! something changed, and falls back to a timeout if a Choreographer callback is ever lost.

use std::os::fd::{AsFd, AsRawFd, RawFd};
use std::path::PathBuf;
use std::sync::Arc;

use log::{error, info, warn};
use smithay::backend::egl::EGLSurface;
use smithay::reexports::wayland_server::{Display, ListeningSocket};

use crate::android::egl;
use crate::android::vsync::Vsync;
use crate::host::{Cmd, Shared};
use crate::pacing::{render_now, Clock, Mode, MonotonicClock, Pacer};
use crate::render::SceneRenderer;
use crate::state::{new_client_state, State};

/// How frames are started (see [`Mode`]).
const PACING: Mode = Mode::OnCommit;
/// A requested vsync callback not seen within this long is treated as lost.
const LOST_AFTER_NS: u64 = 100_000_000;
/// Window size to start with, until the app attaches a surface.
const INITIAL_SIZE: (i32, i32) = (1280, 800);

/// `ANDROKERN_WM=inner` selects the inner window manager; anything else (or nothing) the nested labwc path.
fn wm_inner_from_env() -> bool {
    crate::inner::wm_mode_is_inner(std::env::var("ANDROKERN_WM").ok().as_deref())
}

pub fn run_thread(shared: Arc<Shared>, socket_dir: String) {
    if let Err(e) = run(&shared, &socket_dir) {
        error!("compositor stopped: {e}");
    }
    shared
        .windows
        .store(0, std::sync::atomic::Ordering::Relaxed);
}

/// Owner-only socket (defence in depth: the directory is already private to the app's uid; see docs/SECURITY.md).
fn restrict_socket(path: &std::path::Path) {
    use std::os::unix::fs::PermissionsExt;
    if let Err(e) = std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o600)) {
        log::warn!("could not restrict {}: {e}", path.display());
    }
}

fn run(shared: &Arc<Shared>, socket_dir: &str) -> Result<(), String> {
    let clock = MonotonicClock;
    let (gles, egl_parts) = egl::init()?;
    let vsync = Vsync::spawn()?;

    let mut display: Display<State> = Display::new().map_err(|e| format!("display: {e}"))?;
    let dh = display.handle();
    let sock_path = PathBuf::from(socket_dir).join("wayland-0");
    // A stale socket from a killed run would make bind fail.
    let _ = std::fs::remove_file(&sock_path);
    let listener =
        ListeningSocket::bind_absolute(sock_path.clone()).map_err(|e| format!("socket: {e}"))?;
    restrict_socket(&sock_path);
    info!("listening on {}", sock_path.display());

    // Xwayland (inner window manager): a second socket that only the guest's X server connects to, and a calloop loop
    // that carries the X11 events of the window manager (docs/PHASE6-XWAYLAND.md).
    #[cfg(feature = "xwayland")]
    let xwl_listener = {
        let p = PathBuf::from(socket_dir).join("wayland-xwl");
        let _ = std::fs::remove_file(&p);
        let l = ListeningSocket::bind_absolute(p.clone())
            .map_err(|e| format!("xwayland socket: {e}"))?;
        restrict_socket(&p);
        l
    };
    #[cfg(feature = "xwayland")]
    let mut xloop: smithay::reexports::calloop::EventLoop<'static, State> =
        smithay::reexports::calloop::EventLoop::try_new().map_err(|e| format!("calloop: {e}"))?;

    // xkb data comes with the guest (xkb-data): <rootfs>/usr/share/X11/xkb, where socket_dir is <rootfs>/tmp/xdg.
    let xkb_root = PathBuf::from(socket_dir).join("../../usr/share/X11/xkb");
    let mut state = State::new(&dh, INITIAL_SIZE, 160, 60.0, xkb_root.to_str());
    state.stats = shared.stats.clone();
    state.grips = shared.grips.clone();
    let wm_inner = wm_inner_from_env();
    state.set_wm_inner(wm_inner);
    #[cfg(feature = "xwayland")]
    state.xwl_setup(xloop.handle(), std::path::Path::new(socket_dir));
    state.ime_sink = Some(Box::new(crate::jni_api::publish_ime));
    state.clipboard.sink = Some(Box::new(crate::jni_api::publish_clipboard));
    {
        let sh = shared.clone();
        state.clipboard.poster = Some(Arc::new(move |r| sh.push(Cmd::ClipboardGuest(r))));
    }
    let mut scene = SceneRenderer::new(gles, &state.output);
    info!("frame path: {}", scene.path.name());

    let mut surface: Option<EGLSurface> = None;
    let mut pacer = Pacer::new(LOST_AFTER_NS);
    let mut running = true;
    // When the first client change not yet shown arrived: the start of the commit-to-render latency.
    let mut pending_since: Option<u64> = None;

    while running {
        // Sleep until something happens. While idle (no pending vsync) the timeout is infinite.
        let now0 = clock.now_ns();
        let wake_ns = [
            pacer.timeout_ns(now0),
            state.inner.deadline.map(|d| d.saturating_sub(now0)),
            #[cfg(feature = "xwayland")]
            state.xwl_deadline().map(|d| d.saturating_sub(now0)),
        ]
        .into_iter()
        .flatten()
        .min();
        let timeout_ms: i32 = match wake_ns {
            None => -1,
            Some(ns) => ns.div_ceil(1_000_000).min(i32::MAX as u64) as i32,
        };
        let mut fds = vec![
            libc::pollfd {
                fd: display.backend().poll_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: listener.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: shared.wake_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: vsync.tick_fd() as RawFd,
                events: libc::POLLIN,
                revents: 0,
            },
        ];
        #[cfg(feature = "xwayland")]
        {
            fds.push(libc::pollfd {
                fd: xwl_listener.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            });
            fds.push(libc::pollfd {
                fd: xloop.as_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            });
        }
        // SAFETY: fds is a valid vector of pollfd.
        let n = unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as libc::nfds_t, timeout_ms) };
        if n < 0 && std::io::Error::last_os_error().kind() != std::io::ErrorKind::Interrupted {
            return Err(format!("poll: {}", std::io::Error::last_os_error()));
        }

        // New clients.
        while let Some(stream) = listener.accept().map_err(|e| format!("accept: {e}"))? {
            match dh.clone().insert_client(
                stream,
                new_client_state(shared.clients.clone(), state.inner.active),
            ) {
                Ok(_) => info!("client connected"),
                Err(e) => warn!("client rejected: {e}"),
            }
        }

        #[cfg(feature = "xwayland")]
        {
            while let Some(stream) = xwl_listener.accept().map_err(|e| format!("accept: {e}"))? {
                state.xwl_client_connected(stream);
            }
            // X11 events of the window manager (a channel fed by its reader thread).
            if let Err(e) = xloop.dispatch(Some(std::time::Duration::ZERO), &mut state) {
                warn!("xwayland event loop: {e}");
            }
            state.xwl_tick(clock.now_ns());
        }

        // Commands from the app.
        for cmd in shared.drain() {
            match cmd {
                Cmd::Stop => running = false,
                Cmd::SetSurface {
                    window,
                    width,
                    height,
                    dpi,
                    hz,
                } => {
                    surface = None; // drop the old EGL surface first
                    match window {
                        Some(w) => match egl::window_surface(&egl_parts, w, hz) {
                            Ok(s) => surface = Some(s),
                            Err(e) => error!("attach surface: {e}"),
                        },
                        None => info!("surface detached"),
                    }
                    state.set_output((width, height), dpi, hz);
                }
                Cmd::Resize { width, height, dpi } => {
                    let hz = state
                        .output
                        .current_mode()
                        .map(|m| m.refresh as f32 / 1000.0)
                        .unwrap_or(60.0);
                    state.set_output((width, height), dpi, hz);
                }
                Cmd::SetEnv(u) => state.inner_set_env(u),
                Cmd::WmAction(a) => state.wm_action(a),
                Cmd::SetWmInner(on) => state.set_wm_inner(on),
                Cmd::SetChromeTheme(kv) => state.set_chrome_theme(&kv),
                Cmd::ChromePreview(on) => state.set_chrome_preview(on),
                Cmd::Touch {
                    action,
                    id,
                    x,
                    y,
                    time_ms,
                } => state.touch_event(action, id, x, y, time_ms),
                Cmd::PointerMotion { x, y, time_ms } => state.pointer_motion(x, y, time_ms),
                Cmd::PointerButton {
                    button,
                    down,
                    time_ms,
                } => state.pointer_button(button, down, time_ms),
                Cmd::PointerScroll {
                    v120x,
                    v120y,
                    stop,
                    time_ms,
                } => state.pointer_scroll(v120x, v120y, stop, time_ms),
                Cmd::Ime { edit, time_ms } => state.ime_edit(edit, time_ms),
                Cmd::ClipboardAndroid(t) => state.clipboard_android_text(&t),
                Cmd::ClipboardGuest(r) => state.clipboard_guest_read(r),
                Cmd::Key {
                    keycode,
                    down,
                    time_ms,
                } => state.key_event(keycode, down, time_ms),
            }
        }

        // Protocol requests from clients (commits, new windows ...).
        if let Err(e) = display.dispatch_clients(&mut state) {
            return Err(format!("dispatch: {e}"));
        }
        state.clipboard_poll();
        shared
            .windows
            .store(state.windows.len(), std::sync::atomic::Ordering::Relaxed);
        state.inner_tick(clock.now_ns());

        // Pacing. Changes ask for a vsync; the vsync (or the loss timeout) renders.
        let now = clock.now_ns();
        let changed = std::mem::take(&mut state.dirty);
        if changed && pending_since.is_none() {
            pending_since = Some(now);
        }
        let mut render_at: Option<u64> = None;
        if fds[3].revents != 0 {
            if let Some(ts) = vsync.take() {
                if pacer.on_vsync() {
                    render_at = Some(ts);
                }
            }
        } else if pacer.on_timeout(now) {
            warn!("vsync callback lost, rendering on timeout");
            render_at = Some(now);
        }
        if render_now(PACING, surface.is_some(), changed) {
            render_at = Some(now);
        }
        let mut drew = false;
        if let Some(ts) = render_at {
            if let Some(target) = surface.as_mut() {
                let t0 = clock.now_ns();
                if let Err(e) = scene.render_frame(&mut state, target, ts) {
                    error!("render: {e}");
                }
                let t1 = clock.now_ns();
                let mut st = state.stats.lock().unwrap_or_else(|e| e.into_inner());
                st.record_render(t1);
                st.record_draw(t1, (t1 - t0) as f64 / 1e6);
                if let Some(p) = pending_since.take() {
                    st.record_latency(t1, t1.saturating_sub(p) as f64 / 1e6);
                }
                drew = true;
            }
            pacer.rendered(); // with no surface there is nothing to draw until one is attached
        }
        if surface.is_none() {
            // Remember changes for when a surface appears (set_output marks dirty then too).
            state.dirty |= changed;
        } else if PACING == Mode::Vsync && !drew && (changed || pacer.is_dirty()) {
            // Not drawn yet: ask for a vsync. (Changes made before this iteration's render are already in it.)
            if pacer.mark_dirty(clock.now_ns()) {
                vsync.request();
            }
        }
        if let Err(e) = display.flush_clients() {
            return Err(format!("flush: {e}"));
        }
    }

    info!("compositor loop ended");
    let _ = std::fs::remove_file(&sock_path);
    drop(surface);
    Ok(())
}
