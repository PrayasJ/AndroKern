// SPDX-License-Identifier: GPL-3.0-or-later
//! JNI surface of `dev.androkern.app.desktop.CompositorHost` plus the existing `CompositorBridge.nativeVersion`.
//!
//! Rules: nothing panics across the boundary (every entry runs under `catch_unwind`), a bad or stale handle is
//! ignored, and `nativeStart` returns 0 on failure instead of throwing.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::OnceLock;

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jfloat, jint, jlong, jstring};
use jni::{JNIEnv, JavaVM};
use log::{error, info};

use crate::handles::HandleTable;
use crate::host::{Cmd, NativeSurface, Shared};
use crate::ime::{Delete, Edit, ImeState, Preedit};
use crate::pacing::{Clock, MonotonicClock};

fn table() -> &'static HandleTable<Shared> {
    static T: OnceLock<HandleTable<Shared>> = OnceLock::new();
    T.get_or_init(HandleTable::default)
}

fn init_logging() {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        #[cfg(target_os = "android")]
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Info)
                .with_tag("AndroKernCompositor"),
        );
        // Panics go to logcat with their location; `guard` then keeps them from reaching the JVM.
        std::panic::set_hook(Box::new(|info| error!("PANIC: {info}")));
    });
}

/// Runs `f`, turning a panic into `default` (and a log line) so it never unwinds into the JVM.
fn guard<R>(what: &str, default: R, f: impl FnOnce() -> R) -> R {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(v) => v,
        Err(_) => {
            error!("panic in {what}");
            default
        }
    }
}

fn now_ms() -> u32 {
    (MonotonicClock.now_ns() / 1_000_000) as u32
}

fn with_handle(h: jlong, f: impl FnOnce(&Shared)) {
    if let Some(s) = table().get(h as u64) {
        f(&s);
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_CompositorBridge_nativeVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    guard("nativeVersion", std::ptr::null_mut(), || {
        init_logging();
        info!("compositor library {} loaded", crate::version());
        env.new_string(crate::version())
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeStart(
    mut env: JNIEnv,
    class: JClass,
    socket_dir: JString,
) -> jlong {
    guard("nativeStart", 0, || {
        init_logging();
        remember_callback(&env, &class);
        let dir: String = match env.get_string(&socket_dir) {
            Ok(s) => s.into(),
            Err(e) => {
                error!("socket dir: {e}");
                return 0;
            }
        };
        start(dir)
    })
}

#[cfg(target_os = "android")]
fn start(dir: String) -> jlong {
    let shared = match Shared::new() {
        Ok(s) => s,
        Err(e) => {
            error!("shared state: {e}");
            return 0;
        }
    };
    let for_thread = shared.clone();
    let thread = std::thread::Builder::new()
        .name("ak-compositor".into())
        .spawn(move || crate::android::run::run_thread(for_thread, dir));
    match thread {
        Ok(t) => {
            *shared.thread.lock().unwrap_or_else(|e| e.into_inner()) = Some(t);
            table().insert(shared) as jlong
        }
        Err(e) => {
            error!("spawn compositor thread: {e}");
            0
        }
    }
}

#[cfg(not(target_os = "android"))]
fn start(_dir: String) -> jlong {
    error!("the compositor runs on Android only");
    0
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeSetSurface(
    env: JNIEnv,
    _class: JClass,
    h: jlong,
    surface: JObject,
    width: jint,
    height: jint,
    dpi: jint,
    hz: jfloat,
) {
    guard("nativeSetSurface", (), || {
        let window = window_from(&env, &surface);
        with_handle(h, |s| {
            s.push(Cmd::SetSurface {
                window,
                width,
                height,
                dpi,
                hz,
            })
        });
    })
}

#[cfg(target_os = "android")]
fn window_from(env: &JNIEnv, surface: &JObject) -> Option<NativeSurface> {
    if surface.as_raw().is_null() {
        return None;
    }
    // SAFETY: env and surface are valid for this call; NativeWindow takes its own reference.
    unsafe { ndk::native_window::NativeWindow::from_surface(env.get_raw(), surface.as_raw()) }
}

#[cfg(not(target_os = "android"))]
fn window_from(_env: &JNIEnv, _surface: &JObject) -> Option<NativeSurface> {
    None
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeResize(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    width: jint,
    height: jint,
    dpi: jint,
) {
    guard("nativeResize", (), || {
        with_handle(h, |s| s.push(Cmd::Resize { width, height, dpi }))
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeTouch(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    action: jint,
    pointer_id: jint,
    x: jfloat,
    y: jfloat,
) {
    guard("nativeTouch", (), || {
        with_handle(h, |s| {
            s.push(Cmd::Touch {
                action,
                id: pointer_id,
                x,
                y,
                time_ms: now_ms(),
            })
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeKey(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    keycode: jint,
    down: jboolean,
    _meta_state: jint,
) {
    guard("nativeKey", (), || {
        with_handle(h, |s| {
            s.push(Cmd::Key {
                keycode,
                down: down != 0,
                time_ms: now_ms(),
            })
        })
    })
}

/// Phase 5: display facts the compositor cannot see (kept apart from the Phase 3/4 entry points).
/// `window_mode`: 0 fullscreen, 1 split-screen, 2 freeform, 3 picture-in-picture; `posture`: 0 flat, 1 tabletop, 2 book;
/// the hinge strip is `hingeLeft..hingeRight` x `hingeTop..hingeBottom` in window pixels (all zero for none).
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeSetEnvironment(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    rotation: jint,
    inset_left: jint,
    inset_top: jint,
    inset_right: jint,
    inset_bottom: jint,
    ime_px: jint,
    mouse: jboolean,
    hw_keyboard: jboolean,
    window_mode: jint,
    posture: jint,
    hinge_left: jint,
    hinge_top: jint,
    hinge_right: jint,
    hinge_bottom: jint,
) {
    guard("nativeSetEnvironment", (), || {
        with_handle(h, |s| {
            s.push(Cmd::SetEnv(crate::inner::EnvUpdate {
                rotation,
                insets: [inset_left, inset_top, inset_right, inset_bottom],
                ime_px,
                mouse: mouse != 0,
                hw_keyboard: hw_keyboard != 0,
                window_mode,
                posture,
                hinge: [hinge_left, hinge_top, hinge_right, hinge_bottom],
            }))
        })
    })
}

/// Selects the window manager (true = inner, false = nested labwc); ignored once a window exists.
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeSetWindowManager(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    inner: jboolean,
) {
    guard("nativeSetWindowManager", (), || {
        with_handle(h, |s| s.push(Cmd::SetWmInner(inner != 0)))
    })
}

/// Look Studio: the window chrome theme as `chrome.v1` key=value text (see `chrome_theme`). Unknown keys are ignored and
/// missing ones keep the built-in default, so an empty string resets the look. Applies on the next frame.
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeSetChromeTheme(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    kv: JString,
) {
    guard("nativeSetChromeTheme", (), || {
        let text: String = if kv.as_raw().is_null() {
            String::new()
        } else {
            match env.get_string(&kv) {
                Ok(t) => t.into(),
                Err(_) => return,
            }
        };
        with_handle(h, |s| s.push(Cmd::SetChromeTheme(text)));
    })
}

/// Look Studio: draws two demo windows (active and inactive) and a snap overlay with the real chrome code while no (or
/// one) client window exists. Off by default. Starts the inner window manager itself if none is selected yet.
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeChromePreview(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    enabled: jboolean,
) {
    guard("nativeChromePreview", (), || {
        with_handle(h, |s| s.push(Cmd::ChromePreview(enabled != 0)))
    })
}

/// Inner window manager action: 0 toggle the switcher, 1 close, 2 minimize, 3 maximize/restore, 4 next window.
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeWmAction(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    action: jint,
) {
    guard("nativeWmAction", (), || {
        with_handle(h, |s| s.push(Cmd::WmAction(action)))
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativePointerMotion(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    x: jfloat,
    y: jfloat,
) {
    guard("nativePointerMotion", (), || {
        with_handle(h, |s| {
            s.push(Cmd::PointerMotion {
                x,
                y,
                time_ms: now_ms(),
            })
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativePointerButton(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    button: jint,
    down: jboolean,
) {
    guard("nativePointerButton", (), || {
        with_handle(h, |s| {
            s.push(Cmd::PointerButton {
                button: button.max(0) as u32,
                down: down != 0,
                time_ms: now_ms(),
            })
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativePointerScroll(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    v120x: jint,
    v120y: jint,
    stop: jboolean,
) {
    guard("nativePointerScroll", (), || {
        with_handle(h, |s| {
            s.push(Cmd::PointerScroll {
                v120x,
                v120y,
                stop: stop != 0,
                time_ms: now_ms(),
            })
        })
    })
}

/// One batched `InputConnection` edit. `commit` and `preedit` are null when absent; an empty preedit clears it.
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeImeEdit(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    commit: JString,
    preedit: JString,
    preedit_begin: jint,
    preedit_end: jint,
    del_before_bytes: jint,
    del_after_bytes: jint,
    del_before_chars: jint,
    del_after_chars: jint,
) {
    guard("nativeImeEdit", (), || {
        let mut text = |s: &JString| -> Option<String> {
            if s.as_raw().is_null() {
                None
            } else {
                env.get_string(s).ok().map(|s| s.into())
            }
        };
        let commit = text(&commit);
        let preedit = text(&preedit).map(|t| Preedit {
            text: t,
            begin: preedit_begin,
            end: preedit_end,
        });
        let delete = Delete {
            before_bytes: del_before_bytes.max(0) as u32,
            after_bytes: del_after_bytes.max(0) as u32,
            before_chars: del_before_chars.max(0) as u32,
            after_chars: del_after_chars.max(0) as u32,
        };
        let delete = (delete.before_bytes + delete.after_bytes > 0).then_some(delete);
        let edit = Edit {
            commit,
            preedit,
            delete,
        };
        with_handle(h, |s| {
            s.push(Cmd::Ime {
                edit,
                time_ms: now_ms(),
            })
        })
    })
}

/// Android's clipboard text, pushed by the app only while the desktop has window focus (never polled).
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeClipboardSet(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    text: JString,
) {
    guard("nativeClipboardSet", (), || {
        if text.as_raw().is_null() {
            return;
        }
        if let Ok(t) = env.get_string(&text) {
            let t: String = t.into();
            with_handle(h, |s| s.push(Cmd::ClipboardAndroid(t)));
        }
    })
}

/// Reports text copied in the guest to `CompositorHost.onClipboardText`. Called on the compositor thread. Never logs
/// the text.
pub fn publish_clipboard(text: &str, sensitive: bool) {
    guard("publish_clipboard", (), || {
        let Some(cb) = CALLBACK.get() else {
            return;
        };
        let Ok(mut env) = cb.vm.attach_current_thread_permanently() else {
            return;
        };
        let Ok(text) = env.new_string(text) else {
            return;
        };
        // SAFETY: the global reference is a live `java.lang.Class`; the temporary JClass does not outlive this call.
        let class = unsafe { JClass::from_raw(cb.class.as_obj().as_raw()) };
        let r = env.call_static_method(
            &class,
            "onClipboardText",
            "(Ljava/lang/String;Z)V",
            &[JValue::Object(&text), JValue::Bool(sensitive as jboolean)],
        );
        if r.is_err() {
            let _ = env.exception_clear();
        }
    })
}

/// The JVM and the `CompositorHost` class, kept for calls from the compositor thread: a native thread cannot look up
/// app classes itself.
struct Callback {
    vm: JavaVM,
    class: GlobalRef,
}

static CALLBACK: OnceLock<Callback> = OnceLock::new();

fn remember_callback(env: &JNIEnv, class: &JClass) {
    if CALLBACK.get().is_some() {
        return;
    }
    if let (Ok(vm), Ok(class)) = (env.get_java_vm(), env.new_global_ref(class)) {
        let _ = CALLBACK.set(Callback { vm, class });
    }
}

/// Reports the focused text field to `CompositorHost.onImeState`. Called on the compositor thread.
pub fn publish_ime(st: ImeState) {
    guard("publish_ime", (), || {
        let Some(cb) = CALLBACK.get() else {
            return;
        };
        let Ok(mut env) = cb.vm.attach_current_thread_permanently() else {
            return;
        };
        let Ok(text) = env.new_string(&st.text) else {
            return;
        };
        // SAFETY: the global reference is a live `java.lang.Class`; the temporary JClass does not outlive this call.
        let class = unsafe { JClass::from_raw(cb.class.as_obj().as_raw()) };
        let r = env.call_static_method(
            &class,
            "onImeState",
            "(ZIILjava/lang/String;IIIIIIZ)V",
            &[
                JValue::Bool(st.active as jboolean),
                JValue::Int(st.hint as jint),
                JValue::Int(st.purpose as jint),
                JValue::Object(&text),
                JValue::Int(st.cursor),
                JValue::Int(st.anchor),
                JValue::Int(st.rect_px.0),
                JValue::Int(st.rect_px.1),
                JValue::Int(st.rect_px.2),
                JValue::Int(st.rect_px.3),
                JValue::Bool(st.use_keys as jboolean),
            ],
        );
        if r.is_err() {
            let _ = env.exception_clear();
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeStats(
    env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jstring {
    guard("nativeStats", std::ptr::null_mut(), || {
        let json = table()
            .get(h as u64)
            .map(|s| s.stats_json(MonotonicClock.now_ns()))
            .unwrap_or_else(|| "{}".to_string());
        env.new_string(json)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    })
}

/// Whether a touch at this physical position starts on a title bar or resize grip of an inner-WM window.
#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeGripAt(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    x: jni::sys::jfloat,
    y: jni::sys::jfloat,
) -> jni::sys::jboolean {
    guard("nativeGripAt", 0, || {
        let hit = table().get(h as u64).is_some_and(|s| {
            s.grips
                .lock()
                .map(|g| {
                    g.iter().any(|r| {
                        x >= r[0] as f32 && x < r[2] as f32 && y >= r[1] as f32 && y < r[3] as f32
                    })
                })
                .unwrap_or(false)
        });
        hit as jni::sys::jboolean
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_androkern_app_desktop_CompositorHost_nativeStop(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) {
    guard("nativeStop", (), || stop(h as u64))
}

/// Stops the thread, waits for it (it removes the socket on the way out) and forgets the handle. Idempotent.
fn stop(h: u64) {
    if let Some(s) = table().remove(h) {
        s.push(Cmd::Stop);
        let t = s.thread.lock().unwrap_or_else(|e| e.into_inner()).take();
        if let Some(t) = t {
            if t.join().is_err() {
                error!("compositor thread panicked");
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guard_turns_panics_into_the_default() {
        assert_eq!(guard("t", 7, || -> i32 { panic!("boom") }), 7);
        assert_eq!(guard("t", 7, || 3), 3);
    }

    #[test]
    fn stale_or_zero_handles_are_ignored() {
        with_handle(0, |_| panic!("must not be called"));
        with_handle(12345, |_| panic!("must not be called"));
        stop(0);
        stop(999_999);
    }

    #[test]
    fn stop_removes_the_handle_and_is_idempotent() {
        let s = Shared::new().unwrap();
        let h = table().insert(s.clone());
        assert!(table().get(h).is_some());
        stop(h);
        assert!(table().get(h).is_none());
        assert!(
            matches!(s.drain().as_slice(), [Cmd::Stop]),
            "stop was queued for the thread"
        );
        stop(h);
    }

    #[test]
    fn host_start_fails_cleanly_instead_of_panicking() {
        // Off-device there is no compositor to start: 0 is the documented failure value.
        #[cfg(not(target_os = "android"))]
        assert_eq!(start("/nonexistent".into()), 0);
    }
}
