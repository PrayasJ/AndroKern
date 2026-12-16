package dev.androkern.app.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Simulated MotionEvent streams: raw Android actions go through [TouchMap] and [TouchRouter] exactly as
 * `DesktopInput.onTouch` does, so these cover the whole pure path from event to compositor [Op]s.
 */
class TouchSequenceTest {
    private val DOWN = 0; private val UP = 1; private val MOVE = 2; private val CANCEL = 3
    private fun pdown(i: Int) = 5 or (i shl 8)
    private fun pup(i: Int) = 6 or (i shl 8)

    private class F(val id: Int, val x: Float, val y: Float)

    private val router = TouchRouter(GestureRecognizer().also { it.setScreen(1000, 800) })
    private val sent = mutableListOf<Op>()

    /** Feeds one MotionEvent: [fingers] is every pointer in the event, in Android's index order. */
    private fun ev(t: Long, action: Int, index: Int, vararg fingers: F, tools: IntArray? = null, canceled: Boolean = false): List<Op> {
        val ops = TouchMap.ops(
            action, index, IntArray(fingers.size) { fingers[it].id }, FloatArray(fingers.size) { fingers[it].x },
            FloatArray(fingers.size) { fingers[it].y }, tools, canceled,
        )
        return router.onTouch(ops, t).also { sent += it }
    }

    private fun f(id: Int, x: Float, y: Float) = F(id, x, y)

    private fun assertNothingHeld() {
        var ctrl = false; var left = false; var right = false; var middle = false
        for (op in sent) when (op) {
            is Op.Key -> if (op.evdev == KEY_LEFTCTRL) ctrl = op.down
            is Op.Button -> when (op.code) { Btn.LEFT -> left = op.down; Btn.RIGHT -> right = op.down; Btn.MIDDLE -> middle = op.down }
            else -> {}
        }
        assertTrue(!ctrl && !left && !right && !middle, "held after the sequence: ctrl=$ctrl left=$left right=$right middle=$middle")
    }

    private fun twoFingerScroll(dy: Float, steps: Int) {
        ev(0, DOWN, 0, f(0, 300f, 400f))
        ev(5, pdown(1), 1, f(0, 300f, 400f), f(1, 400f, 400f))
        for (i in 1..steps) ev(10L + i, MOVE, 0, f(0, 300f, 400f + dy * i), f(1, 400f, 400f + dy * i))
    }

    @Test fun twoFingerScrollUpwardsSendsPositiveYAndStopsOnFirstLift() {
        twoFingerScroll(-30f, 4)
        val scrolls = sent.filterIsInstance<Op.Scroll>().filter { !it.stop }
        assertTrue(scrolls.isNotEmpty() && scrolls.all { it.v120y > 0 && it.v120x == 0 }, "fingers up = content up = scroll down (+y): $scrolls")
        val end = ev(100, pup(0), 0, f(0, 300f, 280f), f(1, 400f, 280f))
        assertEquals(listOf(Op.Scroll(0, 0, stop = true)), end)
        ev(110, MOVE, 0, f(1, 400f, 100f))
        assertEquals(emptyList(), ev(120, UP, 0, f(1, 400f, 100f)), "remaining finger: no click")
        assertNothingHeld()
    }

    @Test fun scrollEndsTheSameWhicheverFingerLiftsFirst() {
        twoFingerScroll(-30f, 4)
        // Index 1 lifts first now (ACTION_POINTER_UP with index 1), then the remaining finger.
        val end = ev(100, pup(1), 1, f(0, 300f, 280f), f(1, 400f, 280f))
        assertEquals(listOf(Op.Scroll(0, 0, stop = true)), end)
        assertEquals(emptyList(), ev(110, UP, 0, f(0, 300f, 280f)))
    }

    @Test fun fingersDownTheScreenScrollUp() {
        twoFingerScroll(30f, 4)
        assertTrue(sent.filterIsInstance<Op.Scroll>().filter { !it.stop }.all { it.v120y < 0 })
    }

    @Test fun scrollTotalMatchesFingerTravelAfterTheSlop() {
        // Default config: 60 px = one notch (120). The deciding move is not counted, so 5 more moves of 30 px = 150 px.
        twoFingerScroll(-30f, 6)
        val total = sent.filterIsInstance<Op.Scroll>().sumOf { it.v120y }
        assertEquals(300, total, "5 moves x 30 px at 60 px per notch")
    }

    @Test fun pinchOutHoldsCtrlAndEveryExitReleasesIt() {
        fun pinch() {
            ev(0, DOWN, 0, f(0, 400f, 400f))
            ev(5, pdown(1), 1, f(0, 400f, 400f), f(1, 500f, 400f))
            ev(10, MOVE, 0, f(0, 370f, 400f), f(1, 530f, 400f))
            ev(20, MOVE, 0, f(0, 340f, 400f), f(1, 560f, 400f))
        }
        // 1: normal lift.
        pinch(); ev(30, pup(0), 0, f(0, 340f, 400f), f(1, 560f, 400f)); ev(40, UP, 0, f(1, 560f, 400f)); assertNothingHeld()
        assertTrue(Op.Scroll(0, 0, stop = true) in sent)
        // 2: ACTION_CANCEL.
        sent.clear(); pinch(); ev(30, CANCEL, 0, f(0, 340f, 400f), f(1, 560f, 400f)); assertNothingHeld()
        assertTrue(Op.Key(KEY_LEFTCTRL, false) in sent)
        // 3: a third finger lands.
        sent.clear(); pinch(); ev(30, pdown(2), 2, f(0, 340f, 400f), f(1, 560f, 400f), f(2, 700f, 700f)); assertNothingHeld()
        // 4: the view loses focus (DesktopInput.releaseAll -> router.cancel()).
        router.cancel(); sent.clear()
        pinch(); sent += router.cancel(); assertNothingHeld()
        // After all of that the router is usable again.
        assertEquals(listOf(Op.Move(50f, 50f)), ev(200, DOWN, 0, f(0, 50f, 50f)))
    }

    @Test fun pinchIsPositiveDeltaZoomIn() {
        ev(0, DOWN, 0, f(0, 400f, 400f))
        ev(5, pdown(1), 1, f(0, 400f, 400f), f(1, 500f, 400f))
        ev(10, MOVE, 0, f(0, 360f, 400f), f(1, 540f, 400f))
        ev(20, MOVE, 0, f(0, 300f, 400f), f(1, 600f, 400f))
        assertTrue(sent.filterIsInstance<Op.Scroll>().all { it.v120y <= 0 }, "fingers apart: ctrl+scroll up = zoom in")
        assertTrue(sent.contains(Op.Key(KEY_LEFTCTRL, true)))
    }

    @Test fun twoFingerTapIsOneMiddleClickWhicheverFingerLeavesFirst() {
        ev(0, DOWN, 0, f(0, 300f, 400f)); ev(20, pdown(1), 1, f(0, 300f, 400f), f(1, 400f, 400f))
        val a = ev(120, pup(1), 1, f(0, 300f, 400f), f(1, 400f, 400f))
        assertEquals(listOf(Op.Button(Btn.MIDDLE, true), Op.Button(Btn.MIDDLE, false)), a)
        assertEquals(emptyList(), ev(130, UP, 0, f(0, 300f, 400f)), "the second lift must not click again")
        assertNothingHeld()
    }

    @Test fun twoFingerTapWithJitterInsideTheSlopStillClicks() {
        ev(0, DOWN, 0, f(0, 300f, 400f)); ev(20, pdown(1), 1, f(0, 300f, 400f), f(1, 400f, 400f))
        assertEquals(emptyList(), ev(60, MOVE, 0, f(0, 303f, 402f), f(1, 398f, 399f)))
        assertEquals(2, ev(100, pup(0), 0, f(0, 303f, 402f), f(1, 398f, 399f)).size)
    }

    @Test fun longPressThenSecondFingerLeavesNoButtonHeld() {
        ev(0, DOWN, 0, f(0, 300f, 300f))
        router.onTimer(500)
        ev(600, pdown(1), 1, f(0, 300f, 300f), f(1, 400f, 300f))
        ev(650, pup(1), 1, f(0, 300f, 300f), f(1, 400f, 300f))
        ev(700, UP, 0, f(0, 300f, 300f))
        assertNothingHeld()
    }

    @Test fun dragThenSecondFingerReleasesTheButton() {
        ev(0, DOWN, 0, f(0, 300f, 300f)); router.onTimer(500)
        ev(520, MOVE, 0, f(0, 400f, 300f))
        assertEquals(Op.Button(Btn.LEFT, false), ev(540, pdown(1), 1, f(0, 400f, 300f), f(1, 500f, 300f)).first())
        ev(560, UP, 0, f(1, 500f, 300f)); assertNothingHeld()
    }

    @Test fun aLostLiftDoesNotLeaveAGestureBehind() {
        // Same pointer id goes down twice without an up in between (e.g. events dropped while the view was detached).
        ev(0, DOWN, 0, f(0, 300f, 300f)); router.onTimer(500)
        ev(520, MOVE, 0, f(0, 400f, 300f)) // drag: left held
        val out = ev(600, DOWN, 0, f(0, 50f, 50f))
        assertEquals(listOf(Op.Button(Btn.LEFT, false), Op.Move(50f, 50f)), out)
    }

    @Test fun systemCancelledLiftIsACancelNotAClick() {
        ev(0, DOWN, 0, f(0, 300f, 300f))
        assertEquals(emptyList(), ev(50, UP, 0, f(0, 300f, 300f), canceled = true))
        assertEquals(listOf(Op.Move(100f, 100f)), ev(100, DOWN, 0, f(0, 100f, 100f)), "ready again")
    }

    @Test fun palmPointersAreDroppedAndDoNotTurnATapIntoATwoFingerGesture() {
        val tools = intArrayOf(1, TouchMap.TOOL_PALM)
        ev(0, DOWN, 0, f(0, 300f, 300f), tools = intArrayOf(1))
        assertEquals(emptyList(), ev(10, pdown(1), 1, f(0, 300f, 300f), f(1, 600f, 700f), tools = tools))
        assertEquals(emptyList(), ev(20, MOVE, 0, f(0, 300f, 300f), f(1, 610f, 710f), tools = tools))
        assertEquals(emptyList(), ev(30, pup(1), 1, f(0, 300f, 300f), f(1, 610f, 710f), tools = tools))
        val tap = ev(60, UP, 0, f(0, 300f, 300f), tools = intArrayOf(1))
        assertEquals(listOf(Op.Move(300f, 300f), Op.Button(Btn.LEFT, true), Op.Button(Btn.LEFT, false)), tap)
    }

    @Test fun movesOnlyCoverTheTrackedFingers() {
        assertEquals(listOf(TouchOp(2, 4, 1f, 2f)), TouchMap.ops(MOVE, 0, intArrayOf(4, 9), floatArrayOf(1f, 5f), floatArrayOf(2f, 6f), intArrayOf(1, TouchMap.TOOL_PALM)))
        assertEquals(emptyList(), TouchMap.ops(UP, 3, intArrayOf(4), floatArrayOf(1f), floatArrayOf(2f)), "bad index is ignored, not a crash")
    }

    @Test fun rawTouchesAreLiftedWhenTheModeChangesOrOnCancel() {
        router.setMode(PointerEmulation.None)
        ev(0, DOWN, 0, f(0, 10f, 10f))
        val out = router.setMode(PointerEmulation.Full)
        assertEquals(listOf(Op.Touch(TouchOp(3, 0, 10f, 10f))), out)
        assertTrue(router.setMode(PointerEmulation.Hover).isEmpty(), "nothing left to lift")
        ev(10, DOWN, 0, f(3, 20f, 20f))
        assertEquals(listOf(Op.Touch(TouchOp(3, 3, 20f, 20f))), router.cancel())
        assertTrue(router.cancel().isEmpty())
        // A finger that lifted normally is not cancelled later.
        ev(20, DOWN, 0, f(1, 5f, 5f)); ev(30, UP, 0, f(1, 5f, 5f))
        assertTrue(router.cancel().isEmpty())
    }

    @Test fun stylusBarrelWithTipIsOnlyARightClick() {
        val b = PointerMap.effectiveButtons(PointerMap.TOOL_STYLUS, PointerMap.BUTTON_STYLUS_PRIMARY, inContact = true)
        assertEquals(PointerMap.BUTTON_SECONDARY, b)
        assertEquals(PointerMap.BUTTON_TERTIARY, PointerMap.effectiveButtons(PointerMap.TOOL_STYLUS, PointerMap.BUTTON_STYLUS_SECONDARY, inContact = true))
        assertEquals(PointerMap.BUTTON_PRIMARY, PointerMap.effectiveButtons(PointerMap.TOOL_STYLUS, 0, inContact = true))
    }

    @Test fun pointerTrackerReleasesAHeldButtonWhenThePenLeavesHover() {
        val p = PointerTracker()
        p.onEvent(1f, 1f, PointerMap.BUTTON_SECONDARY)
        assertEquals(listOf(Op.Button(Btn.RIGHT, false)), p.releaseAll())
        assertTrue(p.releaseAll().isEmpty())
    }
}
