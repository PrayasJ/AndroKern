// SPDX-License-Identifier: GPL-3.0-or-later
//! EGL setup on Android, following the approach of tawc (compositor/src/egl_android.rs, GPL-3.0/MIT): one
//! GLES 3 context created without a surface, plus a native surface type that wraps the app's `ANativeWindow`.

use std::ffi::c_void;
use std::sync::Arc;

use log::info;
use ndk::native_window::NativeWindow;
use smithay::backend::egl::display::EGLDisplayHandle;
use smithay::backend::egl::ffi as egl_ffi;
use smithay::backend::egl::native::EGLNativeSurface;
use smithay::backend::egl::{EGLContext, EGLError, EGLSurface};
use smithay::backend::renderer::gles::GlesRenderer;

pub struct AndroidNativeSurface {
    pub window: NativeWindow,
}

// SAFETY: ANativeWindow reference counting is thread-safe; the compositor thread is the only user.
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
    let ctx_attribs: &[i32] = &[
        egl_ffi::egl::CONTEXT_CLIENT_VERSION as i32,
        3,
        egl_ffi::egl::NONE as i32,
    ];
    let context = egl_ffi::egl::CreateContext(
        display,
        config,
        egl_ffi::egl::NO_CONTEXT,
        ctx_attribs.as_ptr(),
    );
    if context == egl_ffi::egl::NO_CONTEXT {
        return Err("eglCreateContext failed".into());
    }
    Ok((display, config, context))
}

/// The EGL pieces needed to create window surfaces later.
pub struct EglParts {
    pub display: smithay::backend::egl::EGLDisplay,
    pub pixel_format: smithay::backend::egl::display::PixelFormat,
    pub config_id: egl_ffi::egl::types::EGLConfig,
}

/// Creates the context (no surface yet) and the GLES renderer on it.
pub fn init() -> Result<(GlesRenderer, EglParts), String> {
    let (display, config, context) = unsafe { create_raw_egl()? };
    let ctx = unsafe { EGLContext::from_raw(display, config, context) }
        .map_err(|e| format!("EGLContext::from_raw: {e}"))?;
    let parts = EglParts {
        display: ctx.display().clone(),
        pixel_format: ctx.pixel_format().ok_or("no pixel format")?,
        config_id: ctx.config_id(),
    };
    let renderer = unsafe { GlesRenderer::new(ctx) }.map_err(|e| format!("GlesRenderer: {e}"))?;
    Ok((renderer, parts))
}

/// `ANativeWindow_setFrameRate` (API 30) is exported by libnativewindow.so, not libandroid.so, and a link-time reference
/// would stop the whole library from loading where it is missing: look it up at run time instead.
fn request_frame_rate(window: &NativeWindow, hz: f32) {
    type SetFrameRate = unsafe extern "C" fn(*mut ndk_sys::ANativeWindow, f32, i8) -> i32;
    // SAFETY: plain dlopen/dlsym of a documented NDK entry point; the window pointer is the live ANativeWindow we hold.
    unsafe {
        let lib = libc::dlopen(c"libnativewindow.so".as_ptr(), libc::RTLD_NOW);
        if lib.is_null() {
            return;
        }
        let sym = libc::dlsym(lib, c"ANativeWindow_setFrameRate".as_ptr());
        if sym.is_null() {
            return;
        }
        let f: SetFrameRate = std::mem::transmute(sym);
        let r = f(
            window.ptr().as_ptr(),
            hz,
            ndk_sys::ANativeWindow_FrameRateCompatibility::ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT.0 as i8,
        );
        info!("requested {hz} Hz for the window (result {r})");
    }
}

/// Attaches the app's window. `refresh_hz` is the rate to ask Android for: without a vote Android may keep the panel at
/// 60 Hz while only a client's own frame rate is visible (measured on the Brave Ark: swaps blocked for about 13 ms
/// with no touch input although the panel can do 120 Hz). DEFAULT compatibility: we render when clients change, so
/// the frame rate is a request for the highest rate in use, not a promise.
pub fn window_surface(
    parts: &EglParts,
    window: NativeWindow,
    refresh_hz: f32,
) -> Result<EGLSurface, String> {
    if refresh_hz >= 30.0 {
        request_frame_rate(&window, refresh_hz);
    }
    unsafe {
        EGLSurface::new(
            &parts.display,
            parts.pixel_format,
            parts.config_id,
            AndroidNativeSurface { window },
        )
    }
    .map_err(|e| format!("EGLSurface: {e}"))
}
