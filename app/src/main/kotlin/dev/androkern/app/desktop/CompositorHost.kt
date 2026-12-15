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
    @JvmStatic external fun nativeStop(h: Long)
}
