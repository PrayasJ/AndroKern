package dev.androkern.app.desktop

import android.app.Activity
import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.View
import android.view.ViewTreeObserver
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** How Android placed our window (see the Rust `WindowMode`). */
enum class WinMode(val code: Int) { FULLSCREEN(0), SPLIT_SCREEN(1), FREEFORM(2), PICTURE_IN_PICTURE(3) }

/** Fold posture (see the Rust `Posture`). Needs androidx.window, which is not a dependency yet: always FLAT for now. */
enum class FoldPosture(val code: Int) { FLAT(0), TABLETOP(1), BOOK(2) }

/** Inner window manager actions for [DesktopHost.wmAction] (the Rust `ACTION_*` codes). */
enum class WmAction(val code: Int) { SWITCHER(0), CLOSE(1), MINIMIZE(2), MAXIMIZE(3), NEXT(4), SNAP(5) }

/** Everything the compositor's responsive engine needs besides the surface size and density. Plain data: unit tested. */
data class EnvSnapshot(
    val rotation: Int,
    val insetLeft: Int, val insetTop: Int, val insetRight: Int, val insetBottom: Int,
    val imePx: Int,
    val mouse: Boolean,
    val hwKeyboard: Boolean,
    val windowMode: WinMode,
    val posture: FoldPosture = FoldPosture.FLAT,
    val hinge: IntArray = intArrayOf(0, 0, 0, 0),
) {
    // IntArray needs value semantics for the "unchanged, do not resend" check.
    override fun equals(other: Any?) = other is EnvSnapshot && rotation == other.rotation &&
        insetLeft == other.insetLeft && insetTop == other.insetTop && insetRight == other.insetRight && insetBottom == other.insetBottom &&
        imePx == other.imePx && mouse == other.mouse && hwKeyboard == other.hwKeyboard && windowMode == other.windowMode &&
        posture == other.posture && hinge.contentEquals(other.hinge)
    override fun hashCode() = listOf(rotation, insetLeft, insetTop, insetRight, insetBottom, imePx, mouse, hwKeyboard, windowMode, posture, hinge.toList()).hashCode()

    companion object {
        /** Window mode from the activity state. Freeform needs a hidden API, so a multi-window activity counts as split-screen. */
        fun windowMode(inPictureInPicture: Boolean, inMultiWindow: Boolean): WinMode = when {
            inPictureInPicture -> WinMode.PICTURE_IN_PICTURE
            inMultiWindow -> WinMode.SPLIT_SCREEN
            else -> WinMode.FULLSCREEN
        }

        /** The keyboard height to report: only while it is visible, never negative. */
        fun imeHeight(visible: Boolean, bottomPx: Int): Int = if (visible) bottomPx.coerceAtLeast(0) else 0
    }
}

/** Which window manager runs: the default (and the safe fallback) is nested labwc. */
enum class WmChoice(val key: String) {
    NESTED("nested"), INNER("inner");

    companion object {
        /** `ANDROKERN_WM` wins over the debug file `files/androkern-wm`; anything unrecognised means nested. */
        fun resolve(env: String?, file: String?): WmChoice {
            for (v in listOf(env, file)) {
                val k = v?.trim()?.lowercase()
                if (!k.isNullOrEmpty()) return values().firstOrNull { it.key == k } ?: NESTED
            }
            return NESTED
        }

        fun resolve(context: Context): WmChoice = resolve(
            System.getenv("ANDROKERN_WM"),
            runCatching { java.io.File(context.filesDir, "androkern-wm").takeIf { it.isFile }?.readText() }.getOrNull(),
        )
    }
}

/** Collects the Android facts and pushes them to the compositor whenever they change. */
object DesktopEnvironment {
    /** True while pointer input (a mouse, trackpad or stylus hover) was the last-used device, even without a mouse device Android lists. */
    @Volatile private var pointerActive = false
    private var pushNow: (() -> Unit)? = null

    /** Called by the input layer when the last-used device flips between touch and pointer; the compositor then shows or hides the cursor. */
    fun setPointerActive(active: Boolean) {
        if (pointerActive == active) return
        pointerActive = active
        pushNow?.invoke()
    }

    /** Starts watching [view] (the desktop surface); the returned function stops it. */
    fun attach(view: View): () -> Unit {
        val ctx = view.context
        fun push() {
            val insets = ViewCompat.getRootWindowInsets(view)
            val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets?.getInsets(WindowInsetsCompat.Type.ime())
            val activity = ctx as? Activity
            val e = EnvSnapshot(
                rotation = view.display?.rotation ?: 0,
                insetLeft = bars?.left ?: 0, insetTop = bars?.top ?: 0, insetRight = bars?.right ?: 0, insetBottom = bars?.bottom ?: 0,
                imePx = EnvSnapshot.imeHeight(insets?.isVisible(WindowInsetsCompat.Type.ime()) == true, ime?.bottom ?: 0),
                mouse = hasMouse() || pointerActive,
                hwKeyboard = ctx.resources.configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS,
                windowMode = EnvSnapshot.windowMode(activity?.isInPictureInPictureMode == true, activity?.isInMultiWindowMode == true),
            )
            Desktop.host.setEnvironment(e)
        }
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { push() }
        view.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        val im = ctx.getSystemService(Context.INPUT_SERVICE) as InputManager
        val deviceListener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = push()
            override fun onInputDeviceRemoved(id: Int) = push()
            override fun onInputDeviceChanged(id: Int) {}
        }
        im.registerInputDeviceListener(deviceListener, null)
        pushNow = ::push
        push()
        return {
            pushNow = null
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
            im.unregisterInputDeviceListener(deviceListener)
        }
    }

    private fun hasMouse(): Boolean = InputDevice.getDeviceIds().any { id ->
        InputDevice.getDevice(id)?.let { it.supportsSource(InputDevice.SOURCE_MOUSE) && !it.isVirtual } == true
    }
}
