package dev.androkern.app.desktop

import android.view.Surface
import java.io.File

/** What the desktop runner needs from the compositor. [DesktopHost] is the real one; tests use a fake. */
interface CompositorApi {
    /** Starts the compositor; false when the library is missing or it failed. */
    fun start(socketDir: File): Boolean
    fun stop()
    fun stats(): String
}

/** Where the Android surface currently is, kept so it can be re-applied after the compositor (re)starts. */
data class SurfaceConfig(val surface: Surface, val width: Int, val height: Int, val densityDpi: Int, val refreshHz: Float)

/**
 * Safe wrapper over [CompositorHost]: every call is a no-op (or false) when the native library is not present or the
 * compositor is not running, so the UI never crashes on a build without it.
 */
class DesktopHost : CompositorApi {
    @Volatile private var handle = 0L
    @Volatile private var pending: SurfaceConfig? = null

    /** True if libandrokern_compositor.so loads and has the desktop entry points. */
    val available: Boolean get() = nativeAvailable

    val running: Boolean get() = handle != 0L

    override fun start(socketDir: File): Boolean {
        if (!available) return false
        if (handle != 0L) return true
        socketDir.mkdirs()
        val h = guard { CompositorHost.nativeStart(socketDir.path) } ?: 0L
        if (h == 0L) return false
        handle = h
        pending?.let { applySurface(it) }
        return true
    }

    override fun stop() {
        val h = handle
        handle = 0L
        if (h != 0L) guard { CompositorHost.nativeStop(h) }
    }

    /** Attach (or, with null, detach) the Android surface. Remembered and applied as soon as the compositor runs. */
    fun setSurface(cfg: SurfaceConfig?) {
        pending = cfg
        val h = handle
        if (h == 0L) return
        if (cfg == null) guard { CompositorHost.nativeSetSurface(h, null, 0, 0, 0, 0f) } else applySurface(cfg)
    }

    private fun applySurface(c: SurfaceConfig) {
        val h = handle
        if (h != 0L) guard { CompositorHost.nativeSetSurface(h, c.surface, c.width, c.height, c.densityDpi, c.refreshHz) }
    }

    fun resize(width: Int, height: Int, densityDpi: Int) {
        pending = pending?.copy(width = width, height = height, densityDpi = densityDpi)
        val h = handle; if (h != 0L) guard { CompositorHost.nativeResize(h, width, height, densityDpi) }
    }

    fun touch(action: Int, pointerId: Int, x: Float, y: Float) {
        val h = handle; if (h != 0L) guard { CompositorHost.nativeTouch(h, action, pointerId, x, y) }
    }

    fun key(evdev: Int, down: Boolean, metaState: Int) {
        val h = handle; if (h != 0L) guard { CompositorHost.nativeKey(h, evdev, down, metaState) }
    }

    override fun stats(): String {
        val h = handle
        return if (h == 0L) "" else guard { CompositorHost.nativeStats(h) } ?: ""
    }

    private inline fun <T> guard(block: () -> T): T? = try { block() } catch (_: UnsatisfiedLinkError) { null }

    private companion object {
        /** The library may exist without the Phase 3 entry points (an older build): probe them once. */
        val nativeAvailable: Boolean by lazy {
            dev.androkern.app.CompositorBridge.load() && try { CompositorHost.nativeStats(0L); true } catch (_: UnsatisfiedLinkError) { false } catch (_: Throwable) { true }
        }
    }
}
