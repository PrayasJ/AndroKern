package dev.androkern.app.desktop

import android.view.Surface

/**
 * JNI surface of libandrokern_compositor.so (implemented by compositor/src, Phase 3). Names and signatures are a contract:
 * change them only together with the Rust side. Use [DesktopHost], which survives a missing library.
 */
object CompositorHost {
    /** Creates the Wayland socket `wayland-0` in [socketDir] and starts the compositor thread. 0 on failure. */
    @JvmStatic external fun nativeStart(socketDir: String): Long
    @JvmStatic external fun nativeSetSurface(h: Long, s: Surface?, widthPx: Int, heightPx: Int, densityDpi: Int, refreshHz: Float)
    @JvmStatic external fun nativeResize(h: Long, widthPx: Int, heightPx: Int, densityDpi: Int)
    /** [action]: 0 down, 1 up, 2 move, 3 cancel. */
    @JvmStatic external fun nativeTouch(h: Long, action: Int, pointerId: Int, x: Float, y: Float)
    /** [keycode] is a Linux evdev code. */
    @JvmStatic external fun nativeKey(h: Long, keycode: Int, down: Boolean, metaState: Int)
    /** Absolute pointer position in physical pixels; pointer focus follows. */
    @JvmStatic external fun nativePointerMotion(h: Long, x: Float, y: Float)
    /** [button] is a Linux evdev button code (BTN_LEFT = 0x110). */
    @JvmStatic external fun nativePointerButton(h: Long, button: Int, down: Boolean)
    /** Scroll in value120 steps (120 = one notch, positive down/right); [stop] ends a gesture. */
    @JvmStatic external fun nativePointerScroll(h: Long, v120x: Int, v120y: Int, stop: Boolean)
    /** One batched InputConnection edit; null commit/preedit mean absent, an empty preedit clears it. Offsets are UTF-8 bytes. */
    @JvmStatic external fun nativeImeEdit(
        h: Long, commit: String?, preedit: String?, preeditBegin: Int, preeditEnd: Int,
        deleteBeforeBytes: Int, deleteAfterBytes: Int, deleteBeforeChars: Int, deleteAfterChars: Int,
    )
    /** Android's clipboard text, pushed only while the desktop has window focus (Phase 6). Offered to guest clients. */
    @JvmStatic external fun nativeClipboardSet(h: Long, text: String)
    @JvmStatic external fun nativeStats(h: Long): String
    /** True when a touch at this physical position starts on a window title bar or resize grip (inner window manager). */
    @JvmStatic external fun nativeGripAt(h: Long, x: Float, y: Float): Boolean

    // Phase 5 (inner window manager). Separate from the entry points above on purpose.
    /** [windowMode]: 0 fullscreen, 1 split-screen, 2 freeform, 3 picture-in-picture. [posture]: 0 flat, 1 tabletop, 2 book. Hinge in window px (all 0 = none). */
    @JvmStatic external fun nativeSetEnvironment(
        h: Long, rotation: Int, insetLeft: Int, insetTop: Int, insetRight: Int, insetBottom: Int, imePx: Int,
        mouse: Boolean, hwKeyboard: Boolean, windowMode: Int, posture: Int,
        hingeLeft: Int, hingeTop: Int, hingeRight: Int, hingeBottom: Int,
    )
    /** true = inner window manager, false = nested labwc. Ignored once a window exists, so call it right after [nativeStart]. */
    @JvmStatic external fun nativeSetWindowManager(h: Long, inner: Boolean)
    /** Look Studio: window chrome theme as `chrome.v1` key=value text (docs/PHASE9-CHROME.md). Empty = the built-in look. Applies on the next frame. */
    @JvmStatic external fun nativeSetChromeTheme(h: Long, kv: String)
    /** Look Studio: draws two demo windows with real chrome plus a snap overlay while no (or one) client window exists. Off by default; starts the inner window manager itself if none is selected. */
    @JvmStatic external fun nativeChromePreview(h: Long, enabled: Boolean)
    /** [action]: 0 toggle the switcher, 1 close, 2 minimize, 3 maximize/restore, 4 next window. */
    @JvmStatic external fun nativeWmAction(h: Long, action: Int)
    @JvmStatic external fun nativeStop(h: Long)

    /** Receives the focused text field; set by [DesktopHost]. Called on the compositor thread. */
    @JvmStatic @Volatile var imeListener: ((ImeField) -> Unit)? = null

    /** Receives text copied in the guest (text, sensitive); set by [DesktopHost]. Called on the compositor thread. */
    @JvmStatic @Volatile var clipboardListener: ((String, Boolean) -> Unit)? = null

    /** Called from native code (the compositor thread) when a guest copies text: name and signature are a contract. */
    @JvmStatic fun onClipboardText(text: String, sensitive: Boolean) {
        clipboardListener?.invoke(text, sensitive)
    }

    /** Called from native code (the compositor thread) when the focused text field changes: name and signature are a contract. */
    @JvmStatic fun onImeState(
        active: Boolean, hint: Int, purpose: Int, text: String, cursor: Int, anchor: Int,
        x: Int, y: Int, w: Int, h: Int, useKeys: Boolean,
    ) {
        imeListener?.invoke(ImeField(active, hint, purpose, text, cursor, anchor, x, y, w, h, useKeys))
    }
}
