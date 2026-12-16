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
    @Volatile private var env: EnvSnapshot? = null
    @Volatile private var chromeTheme: String? = null
    @Volatile private var chromePreview: Boolean = false

    /** Window manager for the next start: true = inner, false = nested labwc (the default). */
    @Volatile var innerWm: Boolean = false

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
        guard { CompositorHost.nativeSetWindowManager(h, innerWm) }
        // The preview may start its own inner window manager, so it goes after the explicit choice above.
        chromeTheme?.let { t -> guard { CompositorHost.nativeSetChromeTheme(h, t) } }
        if (chromePreview) guard { CompositorHost.nativeChromePreview(h, true) }
        env?.let { applyEnv(it) }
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

    /** Display facts for the responsive engine (rotation, insets, keyboard, window mode ...); remembered across restarts. */
    fun setEnvironment(e: EnvSnapshot) {
        if (e == env) return
        env = e
        applyEnv(e)
    }

    private fun applyEnv(e: EnvSnapshot) {
        val h = handle
        if (h == 0L) return
        guard {
            CompositorHost.nativeSetEnvironment(h, e.rotation, e.insetLeft, e.insetTop, e.insetRight, e.insetBottom, e.imePx,
                e.mouse, e.hwKeyboard, e.windowMode.code, e.posture.code, e.hinge[0], e.hinge[1], e.hinge[2], e.hinge[3])
        }
    }

    /**
     * Look Studio: the window chrome theme (`chrome.v1` text, see docs/PHASE9-CHROME.md). Remembered, so it is re-applied
     * when the compositor (re)starts or the surface is recreated; an empty string selects the built-in look. Applies live.
     */
    fun setChromeTheme(kv: String) {
        if (kv == chromeTheme) return
        chromeTheme = kv
        val h = handle; if (h != 0L) guard { CompositorHost.nativeSetChromeTheme(h, kv) }
    }

    /** Look Studio: demo windows with real chrome before a session runs (off by default; remembered across restarts). */
    fun setChromePreview(enabled: Boolean) {
        if (enabled == chromePreview) return
        chromePreview = enabled
        val h = handle; if (h != 0L) guard { CompositorHost.nativeChromePreview(h, enabled) }
    }

    /** Inner window manager action (see [WmAction]). */
    fun wmAction(a: WmAction) {
        val h = handle; if (h != 0L) guard { CompositorHost.nativeWmAction(h, a.code) }
    }

    fun touch(action: Int, pointerId: Int, x: Float, y: Float) {
        val h = handle; if (h != 0L) guard { CompositorHost.nativeTouch(h, action, pointerId, x, y) }
    }

    /** True when a touch here (physical px) belongs to a window title bar or resize grip. Safe on any thread. */
    fun gripAt(x: Float, y: Float): Boolean {
        val h = handle
        return h != 0L && (guard { CompositorHost.nativeGripAt(h, x, y) } ?: false)
    }

    fun key(evdev: Int, down: Boolean, metaState: Int) {
        val h = handle; if (h != 0L) guard { CompositorHost.nativeKey(h, evdev, down, metaState) }
    }

    fun pointerMotion(x: Float, y: Float) { val h = handle; if (h != 0L) guard { CompositorHost.nativePointerMotion(h, x, y) } }
    fun pointerButton(button: Int, down: Boolean) { val h = handle; if (h != 0L) guard { CompositorHost.nativePointerButton(h, button, down) } }
    fun pointerScroll(v120x: Int, v120y: Int, stop: Boolean) { val h = handle; if (h != 0L) guard { CompositorHost.nativePointerScroll(h, v120x, v120y, stop) } }

    fun imeEdit(e: ImeEdit) {
        val h = handle
        if (h != 0L) guard {
            CompositorHost.nativeImeEdit(h, e.commit, e.preedit, e.preeditBegin, e.preeditEnd,
                e.deleteBeforeBytes, e.deleteAfterBytes, e.deleteBeforeChars, e.deleteAfterChars)
        }
    }

    /** Where the compositor reports the focused text field (on the compositor thread). */
    fun setImeListener(l: ((ImeField) -> Unit)?) { CompositorHost.imeListener = l }

    /** Android's clipboard text for the guest. */
    fun clipboardSet(text: String) { val h = handle; if (h != 0L) guard { CompositorHost.nativeClipboardSet(h, text) } }

    /** Where text copied in the guest arrives (on the compositor thread). */
    fun setClipboardListener(l: ((String, Boolean) -> Unit)?) { CompositorHost.clipboardListener = l }

    /** Sends one operation of the touch/pointer/keyboard layer; haptics and edge swipes are for the view, not the compositor. */
    fun send(op: Op) {
        when (op) {
            is Op.Touch -> touch(op.op.action, op.op.pointerId, op.op.x, op.op.y)
            is Op.Move -> pointerMotion(op.x, op.y)
            is Op.Button -> pointerButton(op.code, op.down)
            is Op.Scroll -> pointerScroll(op.v120x, op.v120y, op.stop)
            is Op.Key -> key(op.evdev, op.down, 0)
            Op.Haptic, is Op.EdgeSwipe -> {}
        }
    }

    override fun stats(): String {
        val h = handle
        return if (h == 0L) "" else guard { CompositorHost.nativeStats(h) } ?: ""
    }

    private inline fun <T> guard(block: () -> T): T? = try { block() } catch (_: UnsatisfiedLinkError) { null }

    private companion object {
        /** The library may exist without the Phase 3 entry points (an older build): probe them once. */
        val nativeAvailable: Boolean by lazy {
            dev.androkern.app.CompositorBridge.load() && try { CompositorHost.nativeStats(0L); true } catch (e: UnsatisfiedLinkError) { android.util.Log.w("AndroKern", "compositor entry points missing: ${e.message}"); false } catch (_: Throwable) { true }
        }
    }
}
