package dev.androkern.app.desktop

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.InputDevice as AndroidInputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Android side of desktop input for one view: turns MotionEvents and KeyEvents into [Op]s (gestures, hardware pointer,
 * hardware keyboard), tracks the input mode and holds the IME state. The logic is in the pure classes
 * ([GestureRecognizer], [PointerMap], [KeyForwarder], [InputModeDetector], [ImeSession]); this class is the thin glue to
 * Android and is checked on a device. Everything runs on the main thread.
 */
class DesktopInput(private val host: DesktopHost, private val view: View, densityDpi: Int) {
    private val handler = Handler(Looper.getMainLooper())
    private val router = TouchRouter(GestureRecognizer(GestureConfig(
        slopPx = 9f * densityDpi / 160f,
        edgePx = 12f * densityDpi / 160f,
        edgeSwipePx = 48f * densityDpi / 160f,
        // One notch is 15 logical px for the client; the guest runs at the desktop scale, so travel 1:1 with the finger.
        scrollPxPerNotch = 15f * dev.androkern.app.setup.DesktopScale.auto(densityDpi).toFloat(),
        pinchPxPerNotch = 40f * densityDpi / 160f,
    )))
    init { router.recognizer.grabAt = { x, y -> host.gripAt(x, y) } }
    private val pointer = PointerTracker()
    private val keys = KeyForwarder()
    private val detector = InputModeDetector()

    private val _mode = MutableStateFlow(detector.mode)
    /** Touch or Pointer, by last-used device (debounced about 1 s). */
    val inputMode: StateFlow<InputMode> = _mode

    /** Manual override of the mode; null returns to automatic. */
    fun setModeOverride(m: InputMode?) { detector.override = m; publishMode() }

    /** How touch is delivered (see [PointerEmulation]). */
    var touchMode: PointerEmulation
        get() = router.mode
        set(m) { apply(router.setMode(m)) }

    /** A swipe from a screen edge was recognized (the shell decides what it means). */
    var onEdgeSwipe: (Edge) -> Unit = {}

    val ime = ImeSession(sendEdit = { host.imeEdit(it) }, sendKeys = { for (k in it) { host.key(k, true, 0); host.key(k, false, 0) } })

    private val timer = Runnable { apply(router.onTimer(SystemClock.uptimeMillis())); reschedule() }

    fun setScreen(width: Int, height: Int) = router.recognizer.setScreen(width, height)

    private fun used(d: InputDevice, t: Long) { detector.onInput(d, t); publishMode() }

    private fun publishMode() {
        _mode.value = detector.mode
        DesktopEnvironment.setPointerActive(detector.mode == InputMode.Pointer)
    }

    private fun apply(ops: List<Op>) {
        for (op in ops) when (op) {
            Op.Haptic -> view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            is Op.EdgeSwipe -> onEdgeSwipe(op.edge)
            else -> host.send(op)
        }
    }

    private fun reschedule() {
        handler.removeCallbacks(timer)
        router.deadline()?.let { handler.postAtTime(timer, it) }
    }

    fun onTouch(e: MotionEvent): Boolean {
        val tool = e.getToolType(e.actionIndex)
        if (PointerMap.isPointerTool(tool)) return onPointer(e, tool)
        used(InputDevice.Touch, e.eventTime)
        val n = e.pointerCount
        val ops = TouchMap.ops(e.actionMasked, e.actionIndex, IntArray(n) { e.getPointerId(it) }, FloatArray(n) { e.getX(it) }, FloatArray(n) { e.getY(it) },
            tools = IntArray(n) { e.getToolType(it) }, canceled = e.flags and MotionEvent.FLAG_CANCELED != 0)
        apply(router.onTouch(ops, e.eventTime))
        reschedule()
        if (e.actionMasked == MotionEvent.ACTION_UP) view.performClick()
        return true
    }

    /** A mouse, trackpad or stylus pressing (hover and wheel come through [onGenericMotion]). */
    private fun onPointer(e: MotionEvent, tool: Int): Boolean {
        used(if (tool == PointerMap.TOOL_MOUSE) InputDevice.Mouse else InputDevice.Stylus, e.eventTime)
        val ended = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        val buttons = if (ended) 0 else PointerMap.effectiveButtons(tool, e.buttonState, inContact = true)
        apply(pointer.onEvent(e.x, e.y, buttons))
        if (e.actionMasked == MotionEvent.ACTION_UP) view.performClick()
        return true
    }

    fun onGenericMotion(e: MotionEvent): Boolean {
        if (e.source and AndroidInputDevice.SOURCE_CLASS_POINTER == 0) return false
        val tool = e.getToolType(0)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> {
                used(if (tool == PointerMap.TOOL_STYLUS || tool == PointerMap.TOOL_ERASER) InputDevice.Stylus else InputDevice.Mouse, e.eventTime)
                apply(pointer.onEvent(e.x, e.y, PointerMap.effectiveButtons(tool, e.buttonState, inContact = false)))
            }
            MotionEvent.ACTION_SCROLL -> {
                used(InputDevice.Mouse, e.eventTime)
                apply(listOf(Op.Move(e.x, e.y)))
                PointerMap.scroll(e.getAxisValue(MotionEvent.AXIS_HSCROLL), e.getAxisValue(MotionEvent.AXIS_VSCROLL))?.let { apply(listOf(it)) }
            }
            MotionEvent.ACTION_HOVER_EXIT -> apply(pointer.releaseAll())
            else -> return false
        }
        return true
    }

    /** True when the key was handed to the desktop. System keys (back, volume, ...) stay with Android. */
    fun onKey(e: KeyEvent): Boolean {
        val down = when (e.action) { KeyEvent.ACTION_DOWN -> true; KeyEvent.ACTION_UP -> false; else -> return false }
        if (KeyMap.isSystemKey(e.keyCode)) return false
        val ops = keys.onKey(down, e.repeatCount, e.keyCode, e.scanCode)
        if (ops.isEmpty()) return KeyForwarder.evdevFor(e.keyCode, e.scanCode) != null
        if (e.scanCode != 0) used(InputDevice.Keyboard, e.eventTime)
        apply(ops)
        return true
    }

    /** Lets go of whatever is held: the window lost focus, the app paused or the desktop stopped. */
    fun releaseAll() {
        apply(router.cancel() + pointer.releaseAll() + keys.releaseAll())
        handler.removeCallbacks(timer)
    }
}
