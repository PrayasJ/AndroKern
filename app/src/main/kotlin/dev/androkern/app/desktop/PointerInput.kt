package dev.androkern.app.desktop

/** Hardware mouse, trackpad and stylus: Android button flags and scroll axes to compositor pointer operations. */
object PointerMap {
    // android.view.MotionEvent button flags and tool types, repeated so this stays plain Kotlin.
    const val BUTTON_PRIMARY = 1
    const val BUTTON_SECONDARY = 2
    const val BUTTON_TERTIARY = 4
    const val BUTTON_BACK = 8
    const val BUTTON_FORWARD = 16
    const val BUTTON_STYLUS_PRIMARY = 32
    const val BUTTON_STYLUS_SECONDARY = 64
    const val TOOL_FINGER = 1
    const val TOOL_STYLUS = 2
    const val TOOL_MOUSE = 3
    const val TOOL_ERASER = 4

    private val flags = intArrayOf(BUTTON_PRIMARY, BUTTON_SECONDARY, BUTTON_TERTIARY, BUTTON_BACK, BUTTON_FORWARD)
    private val evdev = intArrayOf(Btn.LEFT, Btn.RIGHT, Btn.MIDDLE, Btn.SIDE, Btn.EXTRA)

    /** True for tools that drive the pointer directly instead of going through touch gestures. */
    fun isPointerTool(toolType: Int): Boolean = toolType == TOOL_MOUSE || toolType == TOOL_STYLUS || toolType == TOOL_ERASER

    /**
     * The button state to apply for an event. A mouse reports its own flags. A stylus presses the left button while the
     * tip touches ([inContact]); its barrel buttons are right and middle click. The eraser end is a middle click.
     */
    fun effectiveButtons(toolType: Int, buttonState: Int, inContact: Boolean): Int = when (toolType) {
        TOOL_MOUSE -> buttonState and 0x1f
        TOOL_STYLUS -> {
            val barrel = (if (buttonState and BUTTON_STYLUS_PRIMARY != 0) BUTTON_SECONDARY else 0) or
                (if (buttonState and BUTTON_STYLUS_SECONDARY != 0) BUTTON_TERTIARY else 0)
            // A barrel button replaces the tip's left button (tip + barrel = right click, not left and right together).
            if (barrel != 0) barrel else if (inContact) BUTTON_PRIMARY else 0
        }
        TOOL_ERASER -> if (inContact) BUTTON_TERTIARY else 0
        else -> 0
    }

    /** Releases first (so a button swap never has two down at once), then presses; lowest button first. */
    fun buttonOps(prev: Int, now: Int): List<Op.Button> {
        val out = mutableListOf<Op.Button>()
        for (i in flags.indices) if (prev and flags[i] != 0 && now and flags[i] == 0) out += Op.Button(evdev[i], false)
        for (i in flags.indices) if (prev and flags[i] == 0 && now and flags[i] != 0) out += Op.Button(evdev[i], true)
        return out
    }

    /**
     * Wheel and trackpad scroll. Android reports notches (fractions on precision trackpads) with positive vertical =
     * up and positive horizontal = right; Wayland counts down/right as positive.
     */
    fun scroll(hscroll: Float, vscroll: Float): Op.Scroll? {
        val x = Math.round(hscroll * 120f)
        val y = Math.round(-vscroll * 120f)
        return if (x == 0 && y == 0) null else Op.Scroll(x, y)
    }
}

/** Remembers which buttons are down so a stream of pointer events becomes moves and button edges. */
class PointerTracker {
    private var buttons = 0

    /** Position plus the full current button state: a move, then whatever buttons changed. */
    fun onEvent(x: Float, y: Float, nowButtons: Int): List<Op> {
        val out = mutableListOf<Op>(Op.Move(x, y))
        out += PointerMap.buttonOps(buttons, nowButtons)
        buttons = nowButtons
        return out
    }

    /** Lets go of everything held (view lost focus, desktop stopped). */
    fun releaseAll(): List<Op> {
        val out = PointerMap.buttonOps(buttons, 0)
        buttons = 0
        return out
    }
}
