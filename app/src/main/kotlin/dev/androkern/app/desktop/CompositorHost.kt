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
    @JvmStatic external fun nativeStats(h: Long): String
    @JvmStatic external fun nativeStop(h: Long)

    /** Receives the focused text field; set by [DesktopHost]. Called on the compositor thread. */
    @JvmStatic @Volatile var imeListener: ((ImeField) -> Unit)? = null

    /** Called from native code (the compositor thread) when the focused text field changes: name and signature are a contract. */
    @JvmStatic fun onImeState(
        active: Boolean, hint: Int, purpose: Int, text: String, cursor: Int, anchor: Int,
        x: Int, y: Int, w: Int, h: Int, useKeys: Boolean,
    ) {
        imeListener?.invoke(ImeField(active, hint, purpose, text, cursor, anchor, x, y, w, h, useKeys))
    }
}
