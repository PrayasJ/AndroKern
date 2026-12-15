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
    @JvmStatic external fun nativeStats(h: Long): String

    // Phase 5 (inner window manager). Separate from the entry points above on purpose.
    /** [windowMode]: 0 fullscreen, 1 split-screen, 2 freeform, 3 picture-in-picture. [posture]: 0 flat, 1 tabletop, 2 book. Hinge in window px (all 0 = none). */
    @JvmStatic external fun nativeSetEnvironment(
        h: Long, rotation: Int, insetLeft: Int, insetTop: Int, insetRight: Int, insetBottom: Int, imePx: Int,
        mouse: Boolean, hwKeyboard: Boolean, windowMode: Int, posture: Int,
        hingeLeft: Int, hingeTop: Int, hingeRight: Int, hingeBottom: Int,
    )
    /** true = inner window manager, false = nested labwc. Ignored once a window exists, so call it right after [nativeStart]. */
    @JvmStatic external fun nativeSetWindowManager(h: Long, inner: Boolean)
    /** [action]: 0 toggle the switcher, 1 close, 2 minimize, 3 maximize/restore, 4 next window. */
    @JvmStatic external fun nativeWmAction(h: Long, action: Int)
    @JvmStatic external fun nativeStop(h: Long)
}
