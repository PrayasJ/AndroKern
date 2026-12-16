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

/** Which window manager runs: the default is our inner window manager; nested labwc is opt-in and the fallback for unrecognised values. */
enum class WmChoice(val key: String) {
    NESTED("nested"), INNER("inner");

    companion object {
        /** `ANDROKERN_WM` wins over the debug file `files/androkern-wm`; anything unrecognised means nested; with neither set the default is inner. */
        fun resolve(env: String?, file: String?): WmChoice {
            for (v in listOf(env, file)) {
                val k = v?.trim()?.lowercase()
                if (!k.isNullOrEmpty()) return values().firstOrNull { it.key == k } ?: NESTED
            }
            return INNER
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

    /** Margin the desktop surface keeps from each screen edge so panels are not hidden by the display's rounded corners. */
    @Volatile var cornerPadPx = 0
        set(v) { if (field != v) { field = v; pushNow?.invoke() } }

    /**
     * Margin that makes the corner of a rectangle inset by it visible: a point (p, p) from a corner of radius r lies inside
     * the screen arc when p >= r * (1 - 1/sqrt 2).
     */
    fun cornerPad(maxRadiusPx: Int): Int = if (maxRadiusPx <= 0) 0 else Math.ceil(maxRadiusPx * (1.0 - 1.0 / Math.sqrt(2.0))).toInt()

    /** The largest rounded-corner radius of the display as seen by [view]'s window (0 on square displays). */
    fun maxCornerRadius(view: View): Int {
        val w = view.rootWindowInsets ?: return 0
        return listOf(
            android.view.RoundedCorner.POSITION_TOP_LEFT, android.view.RoundedCorner.POSITION_TOP_RIGHT,
            android.view.RoundedCorner.POSITION_BOTTOM_LEFT, android.view.RoundedCorner.POSITION_BOTTOM_RIGHT,
        ).maxOf { w.getRoundedCorner(it)?.radius ?: 0 }
    }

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
                insetLeft = ((bars?.left ?: 0) - cornerPadPx).coerceAtLeast(0), insetTop = ((bars?.top ?: 0) - cornerPadPx).coerceAtLeast(0),
                insetRight = ((bars?.right ?: 0) - cornerPadPx).coerceAtLeast(0), insetBottom = ((bars?.bottom ?: 0) - cornerPadPx).coerceAtLeast(0),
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
