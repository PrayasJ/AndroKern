package dev.androkern.app.desktop

import kotlin.math.abs
import kotlin.math.hypot

/** Linux evdev button codes (linux/input-event-codes.h). */
object Btn {
    const val LEFT = 0x110
    const val RIGHT = 0x111
    const val MIDDLE = 0x112
    const val SIDE = 0x113
    const val EXTRA = 0x114
}

/** evdev code of the left Control key, held while a pinch is mapped to ctrl+scroll. */
const val KEY_LEFTCTRL = 29

enum class Edge { Left, Right, Bottom }

/** How touch reaches the desktop. Chosen per mode (and, later, per app); [Full] is the default. */
enum class PointerEmulation {
    /** Raw `wl_touch` only: for clients that handle touch themselves. No gestures. */
    None,
    /** `wl_touch` plus a hovering pointer that follows the first finger. */
    Hover,
    /** Compositor-private gestures drive a pointer: tap, long press, two-finger scroll, pinch, drag. */
    Full,
}

/** Something to send to the compositor or the device, produced by the touch router. */
sealed interface Op {
    data class Touch(val op: TouchOp) : Op
    data class Move(val x: Float, val y: Float) : Op
    data class Button(val code: Int, val down: Boolean) : Op
    /** High-resolution scroll steps, 120 per wheel notch; positive is down/right. [stop] ends a scroll gesture. */
    data class Scroll(val v120x: Int, val v120y: Int, val stop: Boolean = false) : Op
    data class Key(val evdev: Int, val down: Boolean) : Op
    /** Long press recognized: the view gives haptic feedback. */
    data object Haptic : Op
    /** A swipe that started at a screen edge: reserved for the shell (switcher, keyboard), not sent to apps. */
    data class EdgeSwipe(val edge: Edge) : Op
}

data class GestureConfig(
    /** Movement below this is still "the same spot" (px). */
    val slopPx: Float = 24f,
    val longPressMs: Long = 450,
    /** A two-finger touch shorter than this, without movement, is a middle click. */
    val twoFingerTapMs: Long = 300,
    /** A touch that starts this close to the left, right or bottom edge is an edge swipe, not a pointer. */
    val edgePx: Float = 20f,
    /** How far an edge swipe has to travel inwards before it counts. */
    val edgeSwipePx: Float = 80f,
    /** Finger travel that equals one wheel notch of scrolling. */
    val scrollPxPerNotch: Float = 60f,
    /** Change of finger distance that equals one notch of ctrl+scroll zoom. */
    val pinchPxPerNotch: Float = 90f,
)

/**
 * Compositor-private touch gestures: turns raw touch operations into pointer operations. Pure and single-threaded:
 * feed it [onTouch] with the operations of one MotionEvent, call [onTimer] when [deadline] passes, send what comes out.
 *
 * - tap: left click at the finger
 * - long press (haptic when it fires): lift without moving = right click; move = left-button drag from the press point
 * - one finger moving before a long press: the pointer follows (hover), no buttons
 * - two fingers moving together: smooth scroll (natural direction); apart/together: pinch = ctrl + scroll
 * - two-finger tap: middle click
 * - three or more fingers, or a finger left over from a two-finger gesture: ignored until all lift
 * - touches that start at the left, right or bottom edge: reserved, reported as [Op.EdgeSwipe]
 * - touches that start where [grabAt] says (title bars, resize grips): press-and-drag with the left button, before the edge rule
 */
class GestureRecognizer(var config: GestureConfig = GestureConfig()) {
    private enum class Phase { Idle, One, Long, Drag, Hover, Two, Scroll, Pinch, Edge, Ignore, Grab }

    private class Pt(var x: Float, var y: Float, val downX: Float, val downY: Float)

    private val fingers = LinkedHashMap<Int, Pt>()
    private var phase = Phase.Idle
    private var downT = 0L
    private var twoT = 0L
    private var edge: Edge? = null
    private var screenW = 0f
    private var screenH = 0f

    /**
     * Asked when a finger goes down: true where the window manager wants the touch at once (a window's title bar or
     * resize grip). Such a touch presses the left button immediately and follows the finger, with no tap, long press,
     * scroll or edge-swipe recognition, so moving and resizing windows by touch is a plain press-and-drag.
     */
    var grabAt: (Float, Float) -> Boolean = { _, _ -> false }

    // Two-finger baseline.
    private var c0x = 0f; private var c0y = 0f; private var d0 = 0f
    private var lastCx = 0f; private var lastCy = 0f; private var lastD = 0f
    private var accX = 0f; private var accY = 0f

    fun setScreen(width: Int, height: Int) { screenW = width.toFloat(); screenH = height.toFloat() }

    /** Absolute time (same clock as the event times) when [onTimer] should run, or null. */
    fun deadline(): Long? = if (phase == Phase.One) downT + config.longPressMs else null

    fun onTimer(t: Long): List<Op> {
        if (phase == Phase.One && t >= downT + config.longPressMs) {
            phase = Phase.Long
            return listOf(Op.Haptic)
        }
        return emptyList()
    }

    /** Drops everything in flight and releases what is held (a button, ctrl). */
    fun cancel(): List<Op> {
        val out = mutableListOf<Op>()
        finish(out)
        fingers.clear()
        phase = Phase.Idle
        return out
    }

    /** One MotionEvent's operations ([TouchMap.ops]) at time [t] (ms). */
    fun onTouch(ops: List<TouchOp>, t: Long): List<Op> {
        val out = mutableListOf<Op>()
        var moved = false
        for (o in ops) when (o.action) {
            0 -> down(o, t, out)
            1 -> up(o, t, out)
            2 -> { fingers[o.pointerId]?.let { it.x = o.x; it.y = o.y; moved = true } }
            else -> { finish(out); fingers.clear(); phase = Phase.Idle }
        }
        if (moved) moved(t, out)
        return out
    }

    private fun down(o: TouchOp, t: Long, out: MutableList<Op>) {
        // A second "down" for a finger we already track means we missed its lift: start from a clean slate rather than
        // leave a button or ctrl held under a gesture that no longer matches the hardware.
        if (fingers.containsKey(o.pointerId)) { finish(out); fingers.clear(); phase = Phase.Idle }
        fingers[o.pointerId] = Pt(o.x, o.y, o.x, o.y)
        when (fingers.size) {
            1 -> {
                downT = t
                val e = edgeOf(o.x, o.y)
                if (grabAt(o.x, o.y)) {
                    phase = Phase.Grab
                    out += Op.Move(o.x, o.y)
                    out += Op.Button(Btn.LEFT, true)
                } else if (e != null) { phase = Phase.Edge; edge = e } else {
                    phase = Phase.One
                    out += Op.Move(o.x, o.y)
                }
            }
            2 -> {
                if (phase == Phase.Edge) { phase = Phase.Ignore; return }
                if (phase == Phase.Grab) { out += Op.Button(Btn.LEFT, false); phase = Phase.Ignore; return }
                if (phase == Phase.Drag) out += Op.Button(Btn.LEFT, false)
                phase = Phase.Two
                twoT = t
                val (cx, cy, d) = metrics()
                c0x = cx; c0y = cy; d0 = d; lastCx = cx; lastCy = cy; lastD = d; accX = 0f; accY = 0f
                out += Op.Move(cx, cy)
            }
            else -> { finish(out); phase = Phase.Ignore }
        }
    }

    private fun up(o: TouchOp, t: Long, out: MutableList<Op>) {
        val p = fingers.remove(o.pointerId) ?: return
        val x = o.x; val y = o.y
        when (phase) {
            Phase.One -> { out += Op.Move(x, y); out += Op.Button(Btn.LEFT, true); out += Op.Button(Btn.LEFT, false) }
            Phase.Long -> {
                out += Op.Move(p.downX, p.downY); out += Op.Button(Btn.RIGHT, true); out += Op.Button(Btn.RIGHT, false)
            }
            Phase.Drag -> out += Op.Button(Btn.LEFT, false)
            Phase.Grab -> { out += Op.Move(x, y); out += Op.Button(Btn.LEFT, false) }
            Phase.Two -> {
                if (t - twoT <= config.twoFingerTapMs) {
                    out += Op.Button(Btn.MIDDLE, true); out += Op.Button(Btn.MIDDLE, false)
                }
                phase = Phase.Ignore
            }
            Phase.Scroll, Phase.Pinch -> { finish(out); phase = Phase.Ignore }
            else -> {}
        }
        if (fingers.isEmpty()) phase = Phase.Idle
        else if (phase != Phase.Ignore) phase = Phase.Ignore
    }

    private fun moved(t: Long, out: MutableList<Op>) {
        when (phase) {
            Phase.One -> {
                val p = fingers.values.first()
                if (dist(p) > config.slopPx) { phase = Phase.Hover; out += Op.Move(p.x, p.y) }
            }
            Phase.Hover -> fingers.values.first().let { out += Op.Move(it.x, it.y) }
            Phase.Long -> {
                val p = fingers.values.first()
                if (dist(p) > config.slopPx) {
                    phase = Phase.Drag
                    out += Op.Button(Btn.LEFT, true)
                    out += Op.Move(p.x, p.y)
                }
            }
            Phase.Drag, Phase.Grab -> fingers.values.first().let { out += Op.Move(it.x, it.y) }
            Phase.Two -> {
                val (cx, cy, d) = metrics()
                val travel = hypot(cx - c0x, cy - c0y)
                val spread = abs(d - d0)
                if (maxOf(travel, spread) <= config.slopPx) return
                lastCx = cx; lastCy = cy; lastD = d
                if (spread > travel) { phase = Phase.Pinch; out += Op.Key(KEY_LEFTCTRL, true) } else phase = Phase.Scroll
            }
            Phase.Scroll -> {
                val (cx, cy, _) = metrics()
                accX += -(cx - lastCx) * 120f / config.scrollPxPerNotch
                accY += -(cy - lastCy) * 120f / config.scrollPxPerNotch
                lastCx = cx; lastCy = cy
                emitScroll(out)
            }
            Phase.Pinch -> {
                val (_, _, d) = metrics()
                accY += -(d - lastD) * 120f / config.pinchPxPerNotch
                lastD = d
                emitScroll(out)
            }
            Phase.Edge -> {
                val p = fingers.values.first()
                val inward = when (edge) {
                    Edge.Left -> p.x - p.downX
                    Edge.Right -> p.downX - p.x
                    Edge.Bottom -> p.downY - p.y
                    null -> 0f
                }
                if (inward >= config.edgeSwipePx) { edge?.let { out += Op.EdgeSwipe(it) }; phase = Phase.Ignore }
            }
            else -> {}
        }
    }

    private fun emitScroll(out: MutableList<Op>) {
        val vx = accX.toInt(); val vy = accY.toInt()
        if (vx != 0 || vy != 0) { accX -= vx; accY -= vy; out += Op.Scroll(vx, vy) }
    }

    /** Ends what the current phase holds: stops a scroll, releases ctrl after a pinch and a button after a drag. */
    private fun finish(out: MutableList<Op>) {
        when (phase) {
            Phase.Scroll -> out += Op.Scroll(0, 0, stop = true)
            Phase.Pinch -> { out += Op.Scroll(0, 0, stop = true); out += Op.Key(KEY_LEFTCTRL, false) }
            Phase.Drag, Phase.Grab -> out += Op.Button(Btn.LEFT, false)
            else -> {}
        }
    }

    private fun metrics(): Triple<Float, Float, Float> {
        val (a, b) = fingers.values.toList().take(2)
        return Triple((a.x + b.x) / 2, (a.y + b.y) / 2, hypot(a.x - b.x, a.y - b.y))
    }

    private fun dist(p: Pt) = hypot(p.x - p.downX, p.y - p.downY)

    private fun edgeOf(x: Float, y: Float): Edge? = when {
        screenW <= 0f -> null
        x < config.edgePx -> Edge.Left
        x > screenW - config.edgePx -> Edge.Right
        y > screenH - config.edgePx -> Edge.Bottom
        else -> null
    }
}

/**
 * Chooses between raw touch and gestures by [mode] and feeds the recognizer. One instance per desktop view; call it on
 * the UI thread and from its timer.
 */
class TouchRouter(val recognizer: GestureRecognizer = GestureRecognizer(), var mode: PointerEmulation = PointerEmulation.Full) {
    private var primary: Int? = null
    /** Raw touches the compositor has been told are down (None and Hover), so a mode switch or cancel can lift them. */
    private val rawDown = LinkedHashMap<Int, TouchOp>()

    private fun trackRaw(o: TouchOp) {
        when (o.action) {
            0, 2 -> rawDown[o.pointerId] = o
            1 -> rawDown.remove(o.pointerId)
            else -> rawDown.clear()
        }
    }

    fun onTouch(ops: List<TouchOp>, t: Long): List<Op> {
        if (mode != PointerEmulation.Full) ops.forEach { trackRaw(it) }
        return route(ops, t)
    }

    private fun route(ops: List<TouchOp>, t: Long): List<Op> = when (mode) {
        PointerEmulation.None -> ops.map { Op.Touch(it) }
        PointerEmulation.Hover -> ops.flatMap { o ->
            if (o.action == 0 && primary == null) primary = o.pointerId
            val follows = o.pointerId == primary && (o.action == 0 || o.action == 2)
            if (o.action == 1 && o.pointerId == primary || o.action == 3) primary = null
            if (follows) listOf(Op.Touch(o), Op.Move(o.x, o.y)) else listOf(Op.Touch(o))
        }
        PointerEmulation.Full -> recognizer.onTouch(ops, t)
    }

    fun onTimer(t: Long): List<Op> = if (mode == PointerEmulation.Full) recognizer.onTimer(t) else emptyList()

    fun deadline(): Long? = if (mode == PointerEmulation.Full) recognizer.deadline() else null

    /** Switching modes in the middle of a gesture must not leave a button or ctrl held. */
    fun setMode(m: PointerEmulation): List<Op> {
        if (m == mode) return emptyList()
        val out = cancel()
        mode = m
        return out
    }

    /** Drops everything in flight: gesture state (button, ctrl) and raw touches still down in the compositor. */
    fun cancel(): List<Op> {
        val out = recognizer.cancel().toMutableList()
        rawDown.values.firstOrNull()?.let { out += Op.Touch(TouchOp(3, it.pointerId, it.x, it.y)) }
        rawDown.clear()
        primary = null
        return out
    }
}
