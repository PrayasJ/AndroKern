// SPDX-License-Identifier: GPL-3.0-or-later
//! AndroKern spike S3: a minimal Smithay 0.7 Wayland compositor inside an Android app.
//! EGL/GLES on the app's `ANativeWindow`, one Wayland socket, xdg_shell + wl_shm + wl_output.
//! EGL setup follows the approach of tawc (compositor/src/egl_android.rs, GPL-3.0/MIT).

use std::ffi::c_void;
use std::os::fd::{AsFd, AsRawFd};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use jni::objects::{JClass, JObject, JString};
use jni::JNIEnv;
use log::{error, info, LevelFilter};
use ndk::native_window::NativeWindow;

use smithay::backend::egl::display::EGLDisplayHandle;
use smithay::backend::egl::ffi as egl_ffi;
use smithay::backend::egl::native::EGLNativeSurface;
use smithay::backend::egl::{EGLContext, EGLError, EGLSurface};
use smithay::backend::renderer::damage::OutputDamageTracker;
use smithay::backend::renderer::element::surface::{render_elements_from_surface_tree, WaylandSurfaceRenderElement};
use smithay::backend::renderer::element::Kind;
use smithay::backend::renderer::gles::GlesRenderer;
use smithay::backend::renderer::utils::on_commit_buffer_handler;
use smithay::backend::renderer::Bind;
use smithay::desktop::utils::send_frames_surface_tree;
use smithay::output::{Mode, Output, PhysicalProperties, Scale, Subpixel};
use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel;
use smithay::reexports::wayland_server::backend::{ClientData, ClientId, DisconnectReason};
use smithay::reexports::wayland_server::protocol::wl_buffer;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::{Client, Display, DisplayHandle, ListeningSocket};
use smithay::utils::{Serial, Transform};
use smithay::wayland::buffer::BufferHandler;
use smithay::wayland::compositor::{CompositorClientState, CompositorHandler, CompositorState};
use smithay::wayland::output::OutputHandler;
use smithay::wayland::shell::xdg::{
    PopupSurface, PositionerState, ToplevelSurface, XdgShellHandler, XdgShellState,
};
use smithay::input::{Seat, SeatHandler, SeatState};
use smithay::wayland::shm::{ShmHandler, ShmState};
use smithay::{delegate_compositor, delegate_output, delegate_shm, delegate_xdg_shell};

const TAG: &str = "AndroKernS3";
const WAIT_MS: u64 = 14;
static TOP_W: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(0);
static TOP_H: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(0);
static RUNNING: AtomicBool = AtomicBool::new(false);
static THREAD: Mutex<Option<JoinHandle<()>>> = Mutex::new(None);

// ---------------------------------------------------------------- EGL on Android

struct AndroidNativeSurface {
    window: NativeWindow,
}

// SAFETY: ANativeWindow reference counting is thread-safe; one owner at a time.
unsafe impl Send for AndroidNativeSurface {}

unsafe impl EGLNativeSurface for AndroidNativeSurface {
    unsafe fn create(
        &self,
        display: &Arc<EGLDisplayHandle>,
        config_id: egl_ffi::egl::types::EGLConfig,
    ) -> Result<*const c_void, EGLError> {
        let attribs: &[i32] = &[egl_ffi::egl::NONE as i32];
        let surface = egl_ffi::egl::CreateWindowSurface(
            display.handle,
            config_id,
            self.window.ptr().as_ptr() as egl_ffi::egl::types::EGLNativeWindowType,
            attribs.as_ptr(),
        );
        if surface == egl_ffi::egl::NO_SURFACE {
            Err(EGLError::BadNativeWindow)
        } else {
            Ok(surface)
        }
    }
}

type RawEgl = (*const c_void, *const c_void, *const c_void);

unsafe fn create_raw_egl() -> Result<RawEgl, String> {
    egl_ffi::make_sure_egl_is_loaded().map_err(|e| format!("load EGL: {e:?}"))?;
    let display = egl_ffi::egl::GetDisplay(egl_ffi::egl::DEFAULT_DISPLAY);
    if display == egl_ffi::egl::NO_DISPLAY {
        return Err("eglGetDisplay failed".into());
    }
    let (mut major, mut minor) = (0i32, 0i32);
    if egl_ffi::egl::Initialize(display, &mut major, &mut minor) == egl_ffi::egl::FALSE {
        return Err("eglInitialize failed".into());
    }
    info!("EGL {major}.{minor}");
    if egl_ffi::egl::BindAPI(egl_ffi::egl::OPENGL_ES_API) == egl_ffi::egl::FALSE {
        return Err("eglBindAPI failed".into());
    }
    let config_attribs: &[i32] = &[
        egl_ffi::egl::SURFACE_TYPE as i32,
        (egl_ffi::egl::WINDOW_BIT | egl_ffi::egl::PBUFFER_BIT) as i32,
        egl_ffi::egl::RENDERABLE_TYPE as i32,
        egl_ffi::egl::OPENGL_ES2_BIT as i32,
        egl_ffi::egl::RED_SIZE as i32,
        8,
        egl_ffi::egl::GREEN_SIZE as i32,
        8,
        egl_ffi::egl::BLUE_SIZE as i32,
        8,
        egl_ffi::egl::ALPHA_SIZE as i32,
        8,
        egl_ffi::egl::NONE as i32,
    ];
    let mut config: egl_ffi::egl::types::EGLConfig = std::ptr::null();
    let mut n = 0i32;
    if egl_ffi::egl::ChooseConfig(display, config_attribs.as_ptr(), &mut config, 1, &mut n)
        == egl_ffi::egl::FALSE
        || n == 0
    {
        return Err("eglChooseConfig failed".into());
    }
    let ctx_attribs: &[i32] = &[egl_ffi::egl::CONTEXT_CLIENT_VERSION as i32, 3, egl_ffi::egl::NONE as i32];
    let context = egl_ffi::egl::CreateContext(display, config, egl_ffi::egl::NO_CONTEXT, ctx_attribs.as_ptr());
    if context == egl_ffi::egl::NO_CONTEXT {
        return Err("eglCreateContext failed".into());
    }
    Ok((display, config, context))
}

// ---------------------------------------------------------------- Wayland state

struct ClientState {
    compositor: CompositorClientState,
}
impl ClientData for ClientState {
    fn initialized(&self, _id: ClientId) {}
    fn disconnected(&self, _id: ClientId, _reason: DisconnectReason) {}
}

struct State {
    compositor_state: CompositorState,
    xdg_shell_state: XdgShellState,
    shm_state: ShmState,
    seat_state: SeatState<State>,
    toplevels: Vec<ToplevelSurface>,
    size: (i32, i32),
    commits: u64,
}

impl CompositorHandler for State {
    fn compositor_state(&mut self) -> &mut CompositorState {
        &mut self.compositor_state
    }
    fn client_compositor_state<'a>(&self, client: &'a Client) -> &'a CompositorClientState {
        &client.get_data::<ClientState>().unwrap().compositor
    }
    fn commit(&mut self, surface: &WlSurface) {
        self.commits += 1;
        on_commit_buffer_handler::<Self>(surface);
    }
}
impl BufferHandler for State {
    fn buffer_destroyed(&mut self, _buffer: &wl_buffer::WlBuffer) {}
}
impl ShmHandler for State {
    fn shm_state(&self) -> &ShmState {
        &self.shm_state
    }
}
impl OutputHandler for State {}
impl SeatHandler for State {
    type KeyboardFocus = WlSurface;
    type PointerFocus = WlSurface;
    type TouchFocus = WlSurface;
    fn seat_state(&mut self) -> &mut SeatState<State> {
        &mut self.seat_state
    }
}
impl XdgShellHandler for State {
    fn xdg_shell_state(&mut self) -> &mut XdgShellState {
        &mut self.xdg_shell_state
    }
    fn new_toplevel(&mut self, surface: ToplevelSurface) {
        let (w, h) = toplevel_size(self.size);
        surface.with_pending_state(|s| {
            s.size = Some((w, h).into());
            s.states.set(xdg_toplevel::State::Activated);
            s.states.set(xdg_toplevel::State::Fullscreen);
        });
        surface.send_configure();
        info!("new toplevel, configured {w}x{h}");
        self.toplevels.push(surface);
    }
    fn new_popup(&mut self, _surface: PopupSurface, _positioner: PositionerState) {}
    fn grab(&mut self, _surface: PopupSurface, _seat: smithay::reexports::wayland_server::protocol::wl_seat::WlSeat, _serial: Serial) {}
    fn reposition_request(&mut self, _surface: PopupSurface, _positioner: PositionerState, _token: u32) {}
    fn toplevel_destroyed(&mut self, surface: ToplevelSurface) {
        self.toplevels.retain(|t| t != &surface);
        info!("toplevel destroyed");
    }
}
delegate_compositor!(State);
delegate_shm!(State);
delegate_xdg_shell!(State);
delegate_output!(State);
smithay::delegate_seat!(State);

// ---------------------------------------------------------------- compositor thread

fn run(window: NativeWindow, socket_dir: String) {
    if let Err(e) = run_inner(window, socket_dir) {
        error!("compositor stopped: {e}");
        let _ = std::fs::write("/data/user/0/dev.androkern.spike.s2/files/s3-rust.log", format!("stopped: {e}\n"));
    }
    RUNNING.store(false, Ordering::SeqCst);
}

fn toplevel_size(full: (i32, i32)) -> (i32, i32) {
    let (w, h) = (TOP_W.load(Ordering::Relaxed), TOP_H.load(Ordering::Relaxed));
    if w > 0 && h > 0 { (w.min(full.0), h.min(full.1)) } else { full }
}

fn percentile(sorted: &[f64], p: f64) -> f64 {
    if sorted.is_empty() {
        return 0.0;
    }
    sorted[(((sorted.len() - 1) as f64) * p).round() as usize]
}

fn run_inner(window: NativeWindow, socket_dir: String) -> Result<(), String> {
    let (raw_display, raw_config, raw_context) = unsafe { create_raw_egl()? };
    let egl_context = unsafe { EGLContext::from_raw(raw_display, raw_config, raw_context) }
        .map_err(|e| format!("EGLContext::from_raw: {e}"))?;
    let egl_display = egl_context.display().clone();
    let pixel_format = egl_context.pixel_format().ok_or("no pixel format")?;
    let config_id = egl_context.config_id();
    let mut renderer = unsafe { GlesRenderer::new(egl_context) }.map_err(|e| format!("GlesRenderer: {e}"))?;
    let mut egl_surface = unsafe {
        EGLSurface::new(&egl_display, pixel_format, config_id, AndroidNativeSurface { window: window.clone() })
    }
    .map_err(|e| format!("EGLSurface: {e}"))?;

    let mut size = (window.width(), window.height());
    info!("surface {}x{}", size.0, size.1);

    let mut display: Display<State> = Display::new().map_err(|e| format!("display: {e}"))?;
    let mut dh: DisplayHandle = display.handle();
    let sock_path = PathBuf::from(&socket_dir).join("wayland-0");
    let listener = ListeningSocket::bind_absolute(sock_path.clone()).map_err(|e| format!("socket: {e}"))?;
    info!("listening on {}", sock_path.display());

    let output = Output::new(
        "android-0".into(),
        PhysicalProperties { size: (0, 0).into(), subpixel: Subpixel::Unknown, make: "AndroKern".into(), model: "S3".into() },
    );
    let _global = output.create_global::<State>(&dh);
    let mode = Mode { size: size.into(), refresh: 60_000 };
    output.change_current_state(Some(mode), Some(Transform::Normal), Some(Scale::Integer(1)), Some((0, 0).into()));
    output.set_preferred(mode);
    let mut tracker = OutputDamageTracker::from_output(&output);

    let mut state = State {
        compositor_state: CompositorState::new::<State>(&dh),
        xdg_shell_state: XdgShellState::new::<State>(&dh),
        shm_state: ShmState::new::<State>(&dh, vec![]),
        seat_state: SeatState::new(),
        toplevels: Vec::new(),
        size,
        commits: 0,
    };

    let mut seat: Seat<State> = state.seat_state.new_wl_seat(&dh, "seat0");
    let _ = seat.add_pointer();
    let start = Instant::now();
    let mut last_swap = Instant::now();
    let mut frame_ms: Vec<f64> = Vec::with_capacity(256);
    let mut last_commits = 0u64;
    let mut last_report = Instant::now();
    let mut frames = 0u64;
    let mut last_want = (0, 0);
    let (mut t_wait, mut t_render, mut t_swap) = (0f64, 0f64, 0f64);

    while RUNNING.load(Ordering::SeqCst) {
        // Wait phase: frame callbacks were just sent, so give clients time to answer with a commit
        // (up to WAIT_MS), then render whatever arrived. Dispatching only once per loop, before a
        // blocking swap, would make every client commit land one frame late (half the frame rate).
        let wait_start = Instant::now();
        let commits_before = state.commits;
        loop {
            while let Some(stream) = listener.accept().map_err(|e| format!("accept: {e}"))? {
                let _ = dh.insert_client(stream, Arc::new(ClientState { compositor: CompositorClientState::default() }));
                info!("client connected");
            }
            display.dispatch_clients(&mut state).map_err(|e| format!("dispatch: {e}"))?;
            display.flush_clients().map_err(|e| format!("flush: {e}"))?;
            let waited = wait_start.elapsed();
            if state.commits != commits_before || waited >= Duration::from_millis(WAIT_MS) || !RUNNING.load(Ordering::SeqCst) {
                break;
            }
            let left = (Duration::from_millis(WAIT_MS) - waited).as_millis().max(1) as i32;
            let mut fds = [
                libc::pollfd { fd: display.backend().poll_fd().as_raw_fd(), events: libc::POLLIN, revents: 0 },
                libc::pollfd { fd: listener.as_raw_fd(), events: libc::POLLIN, revents: 0 },
            ];
            unsafe { libc::poll(fds.as_mut_ptr(), 2, left) };
        }

        t_wait += wait_start.elapsed().as_secs_f64() * 1000.0;
        // resize handling
        let new_size = (window.width(), window.height());
        let want = toplevel_size(new_size);
        if (new_size != size || want != last_want) && new_size.0 > 0 && new_size.1 > 0 {
            last_want = want;
            size = new_size;
            state.size = size;
            let mode = Mode { size: size.into(), refresh: 60_000 };
            output.change_current_state(Some(mode), None, None, None);
            output.set_preferred(mode);
            for t in &state.toplevels {
                t.with_pending_state(|s| s.size = Some(want.into()));
                t.send_configure();
            }
            info!("resized to {}x{}", size.0, size.1);
        }

        // draw
        let r0 = Instant::now();
        let mut elements: Vec<WaylandSurfaceRenderElement<GlesRenderer>> = Vec::new();
        for t in &state.toplevels {
            elements.extend(render_elements_from_surface_tree(
                &mut renderer,
                t.wl_surface(),
                (0, 0),
                1.0,
                1.0,
                Kind::Unspecified,
            ));
        }
        let age = egl_surface.buffer_age().unwrap_or(0) as usize;
        let damage = {
            let mut fb = renderer.bind(&mut egl_surface).map_err(|e| format!("bind: {e}"))?;
            let res = tracker
                .render_output(&mut renderer, &mut fb, age, &elements, [0.07f32, 0.08, 0.12, 1.0])
                .map_err(|e| format!("render: {e:?}"))?;
            res.damage.cloned()
        };
        let r1 = Instant::now();
        t_render += (r1 - r0).as_secs_f64() * 1000.0;
        match damage {
            Some(mut d) if !d.is_empty() => egl_surface.swap_buffers(Some(&mut d)),
            _ => egl_surface.swap_buffers(None),
        }
        .map_err(|e| format!("swap: {e}"))?;
        t_swap += r1.elapsed().as_secs_f64() * 1000.0;

        // frame callbacks
        let now = start.elapsed();
        for t in &state.toplevels {
            send_frames_surface_tree(t.wl_surface(), &output, now, Some(Duration::ZERO), |_, _| Some(output.clone()));
        }

        // statistics
        let t = Instant::now();
        frame_ms.push(t.duration_since(last_swap).as_secs_f64() * 1000.0);
        last_swap = t;
        frames += 1;
        if last_report.elapsed() >= Duration::from_secs(5) {
            let mut s = frame_ms.clone();
            s.sort_by(|a, b| a.partial_cmp(b).unwrap());
            let n_win = s.len().max(1) as f64;
            let avg = s.iter().sum::<f64>() / s.len().max(1) as f64;
            info!(
                "frames={} wait={:.1} render={:.1} swap={:.1} (ms/frame) avg={:.2}ms p50={:.2} p95={:.2} p99={:.2} max={:.2} fps={:.1} commits/s={:.1} toplevels={}",
                frames,
                t_wait / n_win, t_render / n_win, t_swap / n_win,
                avg,
                percentile(&s, 0.50),
                percentile(&s, 0.95),
                percentile(&s, 0.99),
                s.last().copied().unwrap_or(0.0),
                1000.0 / avg.max(0.001),
                (state.commits - last_commits) as f64 / last_report.elapsed().as_secs_f64(),
                state.toplevels.len()
            );
            frame_ms.clear();
            t_wait = 0.0; t_render = 0.0; t_swap = 0.0;
            last_commits = state.commits;
            last_report = Instant::now();
        }
    }
    info!("compositor loop ended");
    let _ = std::fs::remove_file(&sock_path);
    drop(listener);
    Ok(())
}

// ---------------------------------------------------------------- JNI

#[no_mangle]
pub extern "system" fn Java_dev_androkern_spike_Native_start(
    mut env: JNIEnv,
    _class: JClass,
    surface: JObject,
    socket_dir: JString,
) {
    android_logger::init_once(android_logger::Config::default().with_max_level(LevelFilter::Info).with_tag(TAG));
    std::panic::set_hook(Box::new(|i| {
        error!("PANIC: {i}");
        let _ = std::fs::write("/data/user/0/dev.androkern.spike.s2/files/s3-rust.log", format!("PANIC: {i}\n"));
    }));
    info!("Native.start entered");
    let _ = std::fs::write("/data/user/0/dev.androkern.spike.s2/files/s3-rust.log", "start entered\n");
    let dir: String = match env.get_string(&socket_dir) {
        Ok(s) => s.into(),
        Err(e) => {
            error!("socket_dir: {e}");
            return;
        }
    };
    let window = match unsafe { NativeWindow::from_surface(env.get_raw(), surface.as_raw()) } {
        Some(w) => w,
        None => {
            error!("ANativeWindow_fromSurface failed");
            return;
        }
    };
    if RUNNING.swap(true, Ordering::SeqCst) {
        error!("already running");
        return;
    }
    let h = std::thread::Builder::new().name("compositor".into()).spawn(move || run(window, dir)).unwrap();
    *THREAD.lock().unwrap() = Some(h);
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_spike_Native_stop(_env: JNIEnv, _class: JClass) {
    RUNNING.store(false, Ordering::SeqCst);
    if let Some(h) = THREAD.lock().unwrap().take() {
        let _ = h.join();
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_spike_Native_setToplevelSize(_env: JNIEnv, _class: JClass, w: i32, h: i32) {
    TOP_W.store(w, Ordering::Relaxed);
    TOP_H.store(h, Ordering::Relaxed);
}
