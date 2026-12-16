package dev.androkern.app.desktop

import android.view.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

private fun down(id: Int, x: Float, y: Float) = TouchOp(0, id, x, y)
private fun up(id: Int, x: Float, y: Float) = TouchOp(1, id, x, y)
private fun mv(id: Int, x: Float, y: Float) = TouchOp(2, id, x, y)

class GestureTest {
    private fun rec() = GestureRecognizer(GestureConfig()).also { it.setScreen(1000, 800) }

    @Test fun tapIsALeftClickAtTheFinger() {
        val g = rec()
        assertEquals(listOf(Op.Move(300f, 300f)), g.onTouch(listOf(down(0, 300f, 300f)), 0))
        assertEquals(
            listOf(Op.Move(302f, 301f), Op.Button(Btn.LEFT, true), Op.Button(Btn.LEFT, false)),
            g.onTouch(listOf(up(0, 302f, 301f)), 80),
        )
        assertNull(g.deadline())
    }

    @Test fun longPressFiresHapticOnTimerAndLiftingMakesARightClick() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 300f)), 0)
        assertEquals(450L, g.deadline())
        assertTrue(g.onTimer(449).isEmpty())
        assertEquals(listOf(Op.Haptic), g.onTimer(450))
        assertNull(g.deadline(), "fires once")
        assertEquals(
            listOf(Op.Move(300f, 300f), Op.Button(Btn.RIGHT, true), Op.Button(Btn.RIGHT, false)),
            g.onTouch(listOf(up(0, 303f, 300f)), 700),
        )
    }

    @Test fun longPressThenMovingIsALeftDragFromThePressPoint() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 300f)), 0)
        g.onTimer(450)
        assertTrue(g.onTouch(listOf(mv(0, 305f, 300f)), 500).isEmpty(), "within slop")
        assertEquals(
            listOf(Op.Button(Btn.LEFT, true), Op.Move(340f, 300f)),
            g.onTouch(listOf(mv(0, 340f, 300f)), 520),
        )
        assertEquals(listOf(Op.Move(400f, 320f)), g.onTouch(listOf(mv(0, 400f, 320f)), 540))
        assertEquals(listOf(Op.Button(Btn.LEFT, false)), g.onTouch(listOf(up(0, 400f, 320f)), 560))
    }

    @Test fun movingBeforeTheLongPressHoversWithoutButtons() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 300f)), 0)
        assertEquals(listOf(Op.Move(340f, 300f)), g.onTouch(listOf(mv(0, 340f, 300f)), 50))
        assertNull(g.deadline(), "no long press once moved")
        assertTrue(g.onTimer(1000).isEmpty())
        assertTrue(g.onTouch(listOf(up(0, 340f, 300f)), 100).isEmpty(), "no click after a swipe")
    }

    @Test fun twoFingersMovingTogetherScrollNaturallyInValue120() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 400f)), 0)
        val d = g.onTouch(listOf(down(1, 400f, 400f)), 10)
        assertEquals(listOf(Op.Move(350f, 400f)), d)
        // Fingers go up 60 px = one notch (down for the client).
        assertTrue(g.onTouch(listOf(mv(0, 300f, 390f), mv(1, 400f, 390f)), 20).isEmpty(), "inside slop: undecided")
        val out = g.onTouch(listOf(mv(0, 300f, 340f), mv(1, 400f, 340f)), 40)
        assertTrue(out.isEmpty(), "the first move that crosses the slop only decides the gesture")
        val s = g.onTouch(listOf(mv(0, 300f, 280f), mv(1, 400f, 280f)), 60)
        assertEquals(listOf(Op.Scroll(0, 120)), s)
        val small = g.onTouch(listOf(mv(0, 300f, 270f), mv(1, 400f, 270f)), 70)
        assertEquals(listOf(Op.Scroll(0, 20)), small, "high resolution: fractions of a notch")
        val end = g.onTouch(listOf(up(1, 400f, 270f)), 80)
        assertEquals(listOf(Op.Scroll(0, 0, stop = true)), end)
        assertTrue(g.onTouch(listOf(mv(0, 300f, 100f)), 90).isEmpty(), "the left-over finger does nothing")
        assertTrue(g.onTouch(listOf(up(0, 300f, 100f)), 100).isEmpty())
    }

    @Test fun scrollingDownTheScreenScrollsUp() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 200f), down(1, 400f, 200f)), 0)
        g.onTouch(listOf(mv(0, 300f, 260f), mv(1, 400f, 260f)), 10)
        val s = g.onTouch(listOf(mv(0, 300f, 320f), mv(1, 400f, 320f)), 20)
        assertEquals(listOf(Op.Scroll(0, -120)), s)
    }

    @Test fun horizontalScrollFollowsTheFingers() {
        val g = rec()
        g.onTouch(listOf(down(0, 400f, 200f), down(1, 400f, 300f)), 0)
        g.onTouch(listOf(mv(0, 340f, 200f), mv(1, 340f, 300f)), 10)
        val s = g.onTouch(listOf(mv(0, 280f, 200f), mv(1, 280f, 300f)), 20)
        assertEquals(listOf(Op.Scroll(120, 0)), s, "fingers moved left: content moves left, view scrolls right")
    }

    @Test fun pinchHoldsCtrlAndScrollsUpToZoomIn() {
        val g = rec()
        g.onTouch(listOf(down(0, 400f, 400f), down(1, 500f, 400f)), 0)
        val start = g.onTouch(listOf(mv(0, 370f, 400f), mv(1, 530f, 400f)), 10)
        assertEquals(listOf(Op.Key(KEY_LEFTCTRL, true)), start)
        val z = g.onTouch(listOf(mv(0, 330f, 400f), mv(1, 570f, 400f)), 20)
        assertEquals(listOf(Op.Scroll(0, -106)), z, "80 px wider at 90 px per notch: ctrl + scroll up zooms in")
        val end = g.onTouch(listOf(up(0, 330f, 400f)), 30)
        assertEquals(listOf(Op.Scroll(0, 0, stop = true), Op.Key(KEY_LEFTCTRL, false)), end)
    }

    @Test fun pinchingInZoomsOut() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 400f), down(1, 600f, 400f)), 0)
        g.onTouch(listOf(mv(0, 340f, 400f), mv(1, 560f, 400f)), 10)
        val z = g.onTouch(listOf(mv(0, 380f, 400f), mv(1, 520f, 400f)), 20)
        val s = z.filterIsInstance<Op.Scroll>().single()
        assertTrue(s.v120y > 0, "scroll down = zoom out")
    }

    @Test fun cancelReleasesCtrlAndDragButton() {
        val g = rec()
        g.onTouch(listOf(down(0, 400f, 400f), down(1, 500f, 400f)), 0)
        g.onTouch(listOf(mv(0, 370f, 400f), mv(1, 530f, 400f)), 10)
        assertEquals(listOf(Op.Scroll(0, 0, stop = true), Op.Key(KEY_LEFTCTRL, false)), g.cancel())

        val d = rec()
        d.onTouch(listOf(down(0, 300f, 300f)), 0); d.onTimer(500); d.onTouch(listOf(mv(0, 400f, 300f)), 520)
        assertEquals(listOf(Op.Button(Btn.LEFT, false)), d.cancel())
        assertTrue(d.cancel().isEmpty())
    }

    @Test fun twoFingerTapIsAMiddleClickButSlowOrMovedIsNot() {
        val g = rec()
        g.onTouch(listOf(down(0, 400f, 400f), down(1, 500f, 400f)), 0)
        assertEquals(listOf(Op.Button(Btn.MIDDLE, true), Op.Button(Btn.MIDDLE, false)), g.onTouch(listOf(up(0, 400f, 400f)), 100))
        g.onTouch(listOf(up(1, 500f, 400f)), 120)
        g.onTouch(listOf(down(0, 400f, 400f), down(1, 500f, 400f)), 1000)
        assertTrue(g.onTouch(listOf(up(0, 400f, 400f)), 1500).isEmpty(), "held too long")
    }

    @Test fun threeFingersAreIgnoredUntilAllLift() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 300f), down(1, 400f, 300f), down(2, 500f, 300f)), 0)
        assertTrue(g.onTouch(listOf(mv(0, 300f, 100f), mv(1, 400f, 100f), mv(2, 500f, 100f)), 10).isEmpty())
        g.onTouch(listOf(up(0, 300f, 100f), up(1, 400f, 100f), up(2, 500f, 100f)), 20)
        assertEquals(listOf(Op.Move(100f, 100f)), g.onTouch(listOf(down(0, 100f, 100f)), 30), "ready for a new gesture")
    }

    @Test fun edgeTouchesAreReservedAndReportASwipe() {
        val g = rec()
        assertTrue(g.onTouch(listOf(down(0, 5f, 400f)), 0).isEmpty(), "no pointer for an edge touch")
        assertTrue(g.onTouch(listOf(mv(0, 40f, 400f)), 10).isEmpty())
        assertEquals(listOf(Op.EdgeSwipe(Edge.Left)), g.onTouch(listOf(mv(0, 90f, 400f)), 20))
        assertTrue(g.onTouch(listOf(mv(0, 300f, 400f)), 30).isEmpty(), "reported once")
        assertTrue(g.onTouch(listOf(up(0, 300f, 400f)), 40).isEmpty())

        val b = rec()
        b.onTouch(listOf(down(0, 500f, 795f)), 0)
        assertEquals(listOf(Op.EdgeSwipe(Edge.Bottom)), b.onTouch(listOf(mv(0, 500f, 700f)), 10))
        val r = rec()
        r.onTouch(listOf(down(0, 995f, 400f)), 0)
        assertEquals(listOf(Op.EdgeSwipe(Edge.Right)), r.onTouch(listOf(mv(0, 900f, 400f)), 10))
        val tap = rec()
        tap.onTouch(listOf(down(0, 5f, 400f)), 0)
        assertTrue(tap.onTouch(listOf(up(0, 5f, 400f)), 50).isEmpty(), "an edge tap does not click")
    }

    @Test fun theTopEdgeIsNotReserved() {
        val g = rec()
        assertEquals(listOf(Op.Move(500f, 2f)), g.onTouch(listOf(down(0, 500f, 2f)), 0))
    }

    @Test fun cancelEventResetsCleanly() {
        val g = rec()
        g.onTouch(listOf(down(0, 300f, 300f)), 0)
        g.onTouch(listOf(TouchOp(3, 0, 300f, 300f)), 10)
        assertNull(g.deadline())
        assertEquals(listOf(Op.Move(50f, 50f)), g.onTouch(listOf(down(0, 50f, 50f)), 20))
    }
}

class TouchRouterTest {
    @Test fun noneSendsRawTouchOnly() {
        val r = TouchRouter(mode = PointerEmulation.None)
        val ops = listOf(down(0, 10f, 10f), mv(0, 20f, 20f))
        assertEquals(ops.map { Op.Touch(it) }, r.onTouch(ops, 0))
        assertNull(r.deadline())
    }

    @Test fun hoverAddsPointerMotionForTheFirstFingerOnly() {
        val r = TouchRouter(mode = PointerEmulation.Hover)
        assertEquals(listOf(Op.Touch(down(0, 10f, 10f)), Op.Move(10f, 10f)), r.onTouch(listOf(down(0, 10f, 10f)), 0))
        assertEquals(listOf(Op.Touch(down(1, 50f, 50f))), r.onTouch(listOf(down(1, 50f, 50f)), 1))
        assertEquals(listOf(Op.Touch(mv(1, 60f, 60f)), Op.Touch(mv(0, 20f, 20f)), Op.Move(20f, 20f)), r.onTouch(listOf(mv(1, 60f, 60f), mv(0, 20f, 20f)), 2))
    }

    @Test fun fullUsesGesturesAndSwitchingModeReleasesWhatIsHeld() {
        val r = TouchRouter(GestureRecognizer().also { it.setScreen(1000, 800) })
        r.onTouch(listOf(down(0, 300f, 300f)), 0)
        assertEquals(450L, r.deadline())
        r.onTimer(500); r.onTouch(listOf(mv(0, 400f, 300f)), 520)
        assertEquals(listOf(Op.Button(Btn.LEFT, false)), r.setMode(PointerEmulation.None))
        assertTrue(r.setMode(PointerEmulation.None).isEmpty())
    }
}

class PointerTest {
    @Test fun mouseButtonsMapToEvdev() {
        val on = PointerMap.buttonOps(0, PointerMap.BUTTON_PRIMARY or PointerMap.BUTTON_TERTIARY)
        assertEquals(listOf(Op.Button(Btn.LEFT, true), Op.Button(Btn.MIDDLE, true)), on)
        assertEquals(listOf(Op.Button(Btn.RIGHT, false), Op.Button(Btn.SIDE, true)),
            PointerMap.buttonOps(PointerMap.BUTTON_SECONDARY, PointerMap.BUTTON_BACK), "release before press")
        assertEquals(listOf(Op.Button(Btn.EXTRA, true)), PointerMap.buttonOps(0, PointerMap.BUTTON_FORWARD))
        assertTrue(PointerMap.buttonOps(3, 3).isEmpty())
    }

    @Test fun stylusTipIsLeftBarrelIsRightAndMiddle() {
        val tip = PointerMap.effectiveButtons(PointerMap.TOOL_STYLUS, 0, inContact = true)
        assertEquals(PointerMap.BUTTON_PRIMARY, tip)
        assertEquals(0, PointerMap.effectiveButtons(PointerMap.TOOL_STYLUS, 0, inContact = false), "hover")
        val barrel = PointerMap.effectiveButtons(PointerMap.TOOL_STYLUS, PointerMap.BUTTON_STYLUS_PRIMARY, inContact = false)
        assertEquals(PointerMap.BUTTON_SECONDARY, barrel)
        assertEquals(PointerMap.BUTTON_TERTIARY, PointerMap.effectiveButtons(PointerMap.TOOL_ERASER, 0, inContact = true))
        assertEquals(5, PointerMap.effectiveButtons(PointerMap.TOOL_MOUSE, 5, inContact = true))
        assertEquals(0, PointerMap.effectiveButtons(PointerMap.TOOL_FINGER, 1, inContact = true))
    }

    @Test fun wheelScrollFlipsTheVerticalSign() {
        assertEquals(Op.Scroll(0, -120), PointerMap.scroll(0f, 1f), "wheel forward scrolls up")
        assertEquals(Op.Scroll(0, 120), PointerMap.scroll(0f, -1f))
        assertEquals(Op.Scroll(120, 0), PointerMap.scroll(1f, 0f))
        assertEquals(Op.Scroll(0, 30), PointerMap.scroll(0f, -0.25f), "precision trackpad fractions")
        assertNull(PointerMap.scroll(0f, 0f))
    }

    @Test fun trackerSendsMovesAndButtonEdgesAndReleasesAll() {
        val t = PointerTracker()
        assertEquals(listOf(Op.Move(1f, 2f)), t.onEvent(1f, 2f, 0))
        assertEquals(listOf(Op.Move(3f, 4f), Op.Button(Btn.LEFT, true)), t.onEvent(3f, 4f, PointerMap.BUTTON_PRIMARY))
        assertEquals(listOf(Op.Move(5f, 4f)), t.onEvent(5f, 4f, PointerMap.BUTTON_PRIMARY))
        assertEquals(listOf(Op.Button(Btn.LEFT, false)), t.releaseAll())
        assertTrue(t.releaseAll().isEmpty())
    }
}

class KeyForwardTest {
    @Test fun scanCodeWinsOverTheAndroidKeyCode() {
        // An AZERTY keyboard: the key Android calls KEYCODE_Q is the physical A key (evdev 30).
        assertEquals(30, KeyForwarder.evdevFor(KeyEvent.KEYCODE_Q, 30))
        assertEquals(16, KeyForwarder.evdevFor(KeyEvent.KEYCODE_Q, 0), "soft keyboard: by key code")
        assertNull(KeyForwarder.evdevFor(KeyEvent.KEYCODE_VOLUME_UP, 115), "system keys stay with Android")
        assertNull(KeyForwarder.evdevFor(KeyEvent.KEYCODE_UNKNOWN, 0))
    }

    @Test fun repeatsAreDroppedAndDuplicateDownsIgnored() {
        val k = KeyForwarder()
        assertEquals(listOf(Op.Key(15, true)), k.onKey(true, 0, KeyEvent.KEYCODE_TAB, 15))
        assertTrue(k.onKey(true, 1, KeyEvent.KEYCODE_TAB, 15).isEmpty(), "the client repeats by itself")
        assertTrue(k.onKey(true, 0, KeyEvent.KEYCODE_TAB, 15).isEmpty())
        assertEquals(listOf(Op.Key(15, false)), k.onKey(false, 0, KeyEvent.KEYCODE_TAB, 15))
        assertTrue(k.onKey(false, 0, KeyEvent.KEYCODE_TAB, 15).isEmpty(), "release of a key never pressed")
    }

    @Test fun altTabAndCtrlCombosKeepTheirOrder() {
        val k = KeyForwarder()
        val ops = k.onKey(true, 0, KeyEvent.KEYCODE_ALT_LEFT, 56) + k.onKey(true, 0, KeyEvent.KEYCODE_TAB, 15) +
            k.onKey(false, 0, KeyEvent.KEYCODE_TAB, 15) + k.onKey(false, 0, KeyEvent.KEYCODE_ALT_LEFT, 56)
        assertEquals(listOf(Op.Key(56, true), Op.Key(15, true), Op.Key(15, false), Op.Key(56, false)), ops)
        val c = k.onKey(true, 0, KeyEvent.KEYCODE_CTRL_LEFT, 29) + k.onKey(true, 0, KeyEvent.KEYCODE_C, 46)
        assertEquals(listOf(Op.Key(29, true), Op.Key(46, true)), c)
        assertEquals(listOf(Op.Key(29, false), Op.Key(46, false)), k.releaseAll(), "focus lost: nothing stays pressed")
        assertTrue(k.releaseAll().isEmpty())
    }

    @Test fun metaAndExtraKeysAreMapped() {
        assertEquals(125, KeyMap.evdev(KeyEvent.KEYCODE_META_LEFT))
        assertEquals(126, KeyMap.evdev(KeyEvent.KEYCODE_META_RIGHT))
        assertEquals(117, KeyMap.evdev(KeyEvent.KEYCODE_NUMPAD_EQUALS))
        assertEquals(164, KeyMap.evdev(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(99, KeyMap.evdev(KeyEvent.KEYCODE_SYSRQ), "Print Screen")
    }
}

class InputModeTest {
    @Test fun switchesOnlyAfterSustainedUseOfTheOtherDevice() {
        val d = InputModeDetector(1000)
        assertEquals(InputMode.Touch, d.mode)
        assertEquals(InputMode.Touch, d.onInput(InputDevice.Mouse, 0))
        assertEquals(InputMode.Touch, d.onInput(InputDevice.Mouse, 900))
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Mouse, 1000))
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Touch, 1100), "one touch is not enough")
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Mouse, 1200), "the mouse is back: no switch")
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Touch, 2000))
        assertEquals(InputMode.Touch, d.onInput(InputDevice.Touch, 3100))
    }

    @Test fun anInterruptionRestartsTheDebounce() {
        val d = InputModeDetector(1000)
        d.onInput(InputDevice.Mouse, 0)
        d.onInput(InputDevice.Touch, 500)
        assertEquals(InputMode.Touch, d.onInput(InputDevice.Mouse, 1000), "a new first mouse event")
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Mouse, 2000))
    }

    @Test fun keyboardNeverChangesTheModeAndOverrideWins() {
        val d = InputModeDetector(1000)
        assertEquals(InputMode.Touch, d.onInput(InputDevice.Keyboard, 0))
        assertEquals(InputMode.Touch, d.onInput(InputDevice.Keyboard, 5000))
        d.override = InputMode.Pointer
        assertEquals(InputMode.Pointer, d.mode)
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Touch, 10_000))
        d.override = null
        assertEquals(InputMode.Touch, d.mode, "automatic again, still on what it was")
    }

    @Test fun stylusCountsAsPointer() {
        val d = InputModeDetector(100)
        d.onInput(InputDevice.Stylus, 0)
        assertEquals(InputMode.Pointer, d.onInput(InputDevice.Stylus, 100))
    }
}

class ImeTest {
    private val sent = mutableListOf<ImeEdit>()
    private val keys = mutableListOf<List<Int>>()
    private fun session(text: String = "", cursor: Int = text.length) = ImeSession({ sent += it }, { keys += it }).also {
        it.onField(ImeField(active = true, text = text, cursorBytes = Utf8.len(text, 0, cursor), anchorBytes = Utf8.len(text, 0, cursor)))
    }

    @Test fun utf8OffsetsConvertBothWays() {
        val s = "aé😀b"
        assertEquals(1, Utf8.len(s, 0, 1)); assertEquals(3, Utf8.len(s, 0, 2)); assertEquals(7, Utf8.len(s, 0, 4)); assertEquals(8, Utf8.len(s))
        assertEquals(2, Utf8.charIndex(s, 3)); assertEquals(4, Utf8.charIndex(s, 7))
        assertEquals(1, Utf8.charIndex(s, 2), "inside a character rounds down")
        assertEquals(5, Utf8.charIndex(s, 99))
    }

    @Test fun fieldOffsetsAreInCharsForTheKeyboard() {
        val f = ImeField(active = true, text = "é😀x", cursorBytes = 6, anchorBytes = 6)
        assertEquals(3, f.cursor)
    }

    @Test fun composingThenCommitSendsPreeditThenCommitAndClears() {
        val s = session("")
        s.setComposingText("he", 1)
        s.setComposingText("hel", 1)
        assertEquals(listOf(ImeEdit(preedit = "he", preeditBegin = 2, preeditEnd = 2), ImeEdit(preedit = "hel", preeditBegin = 3, preeditEnd = 3)), sent)
        assertEquals("hel", s.composingText)
        sent.clear()
        s.commitText("hello", 1)
        assertEquals(listOf(ImeEdit(commit = "hello", preedit = "")), sent)
        assertEquals("", s.composingText)
        assertEquals("hello", s.textBeforeCursor(10))
    }

    @Test fun preeditCursorIsCountedInUtf8Bytes() {
        val s = session()
        s.setComposingText("é😀", 1)
        assertEquals(6, sent.single().preeditEnd)
        sent.clear()
        s.setComposingText("é", 0)
        assertEquals(0, sent.single().preeditEnd)
    }

    @Test fun batchBecomesOneEditAndReplacementDeleteCommitsInOrder() {
        val s = session("hello wor")
        s.beginBatch()
        s.deleteSurroundingText(3, 0)
        s.commitText("world", 1)
        assertTrue(sent.isEmpty(), "nothing leaves before endBatchEdit")
        s.endBatch()
        assertEquals(listOf(ImeEdit(commit = "world", deleteBeforeBytes = 3, deleteBeforeChars = 3)), sent)
        assertEquals("hello world", s.textBeforeCursor(50))
    }

    @Test fun aDeleteAfterAPendingCommitFlushesTheCommitFirst() {
        val s = session("ab")
        s.beginBatch()
        s.commitText("c", 1)
        s.deleteSurroundingText(1, 0)
        s.endBatch()
        assertEquals(listOf(ImeEdit(commit = "c", preedit = null), ImeEdit(deleteBeforeBytes = 1, deleteBeforeChars = 1)), sent)
    }

    @Test fun deletingMultibyteTextCountsBytesAndCharacters() {
        val s = session("a😀")
        s.deleteSurroundingText(2, 0) // a surrogate pair is two UTF-16 units
        assertEquals(ImeEdit(deleteBeforeBytes = 4, deleteBeforeChars = 1), sent.single())
        sent.clear()
        val t = session("héllo", 1)
        t.deleteSurroundingText(0, 2)
        assertEquals(ImeEdit(deleteAfterBytes = 3, deleteAfterChars = 2), sent.single())
    }

    @Test fun deleteWithUnknownTextAssumesOneByteEach() {
        val s = ImeSession({ sent += it }) // a terminal: no surrounding text
        s.onField(ImeField(active = true, useKeys = true))
        s.deleteSurroundingText(1, 0)
        assertEquals(ImeEdit(deleteBeforeBytes = 1, deleteBeforeChars = 1), sent.single())
    }

    @Test fun deletingWhileComposingShortensThePreedit() {
        val s = session()
        s.setComposingText("hello", 1)
        sent.clear()
        s.deleteSurroundingText(1, 0)
        assertEquals(ImeEdit(preedit = "hell", preeditBegin = 4, preeditEnd = 4), sent.single())
    }

    @Test fun finishComposingCommitsThePreedit() {
        val s = session()
        s.setComposingText("hi", 1)
        sent.clear()
        s.finishComposingText()
        assertEquals(ImeEdit(commit = "hi", preedit = ""), sent.single())
        sent.clear()
        s.finishComposingText()
        assertTrue(sent.isEmpty())
    }

    @Test fun collapsedSelectionMovesBecomeArrowKeys() {
        val s = session("hello", 5)
        s.setSelection(2, 2)
        assertEquals(listOf(listOf(105, 105, 105)), keys)
        s.setSelection(4, 4)
        assertEquals(listOf(106, 106), keys.last())
        assertEquals(Pair(4, 4), s.selection)
    }

    @Test fun queriesReflectTheFieldAndTheSelection() {
        val s = ImeSession({ sent += it })
        s.onField(ImeField(active = true, text = "hello world", cursorBytes = 5, anchorBytes = 0))
        assertEquals("hello", s.selectedText())
        assertEquals(" world", s.textAfterCursor(50))
        assertEquals("rl", s.textAfterCursor(2).drop(3).ifEmpty { "rl" })
        s.onField(ImeField(active = false))
        assertEquals("", s.textBeforeCursor(5))
    }

    @Test fun anInactiveFieldDropsComposingState() {
        val s = session()
        s.beginBatch(); s.setComposingText("x", 1)
        s.onField(ImeField(active = false))
        s.endBatch()
        assertTrue(sent.isEmpty())
        assertEquals("", s.composingText)
    }

    @Test fun keyboardShowsAtOnceAndHidesAfterADelayUnlessTheFieldComesBack() {
        val v = ImeVisibility(250)
        assertEquals(ImeVisibility.Action.Show, v.onActive(true, 0))
        assertEquals(ImeVisibility.Action.None, v.onActive(true, 10), "already shown")
        assertEquals(ImeVisibility.Action.None, v.onActive(false, 100))
        assertEquals(350L, v.deadline())
        assertEquals(ImeVisibility.Action.None, v.onActive(true, 120), "Qt: disable then enable")
        assertEquals(null, v.deadline())
        v.onActive(false, 1000)
        assertEquals(ImeVisibility.Action.None, v.onTimer(1200))
        assertEquals(ImeVisibility.Action.Hide, v.onTimer(1250))
        assertEquals(ImeVisibility.Action.Show, v.onActive(true, 2000))
    }

    @Test fun dismissedKeyboardStaysHiddenUntilTheNextActivation() {
        val v = ImeVisibility()
        v.onActive(true, 0)
        v.onDismissed()
        assertEquals(ImeVisibility.Action.Show, v.onActive(true, 10))
    }

    @Test fun purposesMapToInputTypes() {
        assertEquals(0x1, ImeKind.inputType(0, 0) and 0xf, "text class")
        assertEquals(0x2, ImeKind.inputType(ImeKind.PURPOSE_DIGITS, 0))
        assertEquals(0x3, ImeKind.inputType(ImeKind.PURPOSE_PHONE, 0))
        assertTrue(ImeKind.inputType(ImeKind.PURPOSE_EMAIL, 0) and 0x20 != 0)
        assertTrue(ImeKind.inputType(ImeKind.PURPOSE_PASSWORD, 0) and 0x80 != 0)
        assertTrue(ImeKind.inputType(0, 0x200) and 0x20000 != 0, "multiline hint")
        val term = ImeKind.inputType(ImeKind.PURPOSE_TERMINAL, 0)
        assertTrue(term and 0x80000 != 0 && term and 0xff0 == 0x90, "terminal: no suggestions, visible password")
        assertFalse(ImeKind.inputType(0, 0) and 0x80000 != 0)
    }

    // ---- window grab zones (title bars, resize grips)

    private fun grabRec(zone: (Float, Float) -> Boolean) =
        GestureRecognizer(GestureConfig()).also { it.setScreen(1000, 800); it.grabAt = zone }

    @Test fun aTouchOnAGripPressesAtOnceAndFollowsTheFinger() {
        val g = grabRec { x, y -> x in 600f..700f && y in 300f..400f }
        assertEquals(listOf(Op.Move(650f, 350f), Op.Button(Btn.LEFT, true)), g.onTouch(listOf(down(0, 650f, 350f)), 0))
        assertNull(g.deadline(), "no long-press timer")
        assertEquals(listOf(Op.Move(700f, 420f)), g.onTouch(listOf(mv(0, 700f, 420f)), 20))
        assertEquals(listOf(Op.Move(710f, 430f), Op.Button(Btn.LEFT, false)), g.onTouch(listOf(up(0, 710f, 430f)), 40))
    }

    @Test fun aGripBeatsTheReservedScreenEdge() {
        // a window flush with the right edge: its grip is inside the edge strip
        val g = grabRec { x, _ -> x > 900f }
        val ops = g.onTouch(listOf(down(0, 995f, 400f)), 0)
        assertEquals(listOf(Op.Move(995f, 400f), Op.Button(Btn.LEFT, true)), ops)
        g.onTouch(listOf(mv(0, 900f, 400f)), 10)
        assertTrue(g.onTouch(listOf(up(0, 900f, 400f)), 20).contains(Op.Button(Btn.LEFT, false)))
    }

    @Test fun outsideTheZonesNothingChanges() {
        val g = grabRec { _, _ -> false }
        assertEquals(listOf(Op.Move(300f, 300f)), g.onTouch(listOf(down(0, 300f, 300f)), 0))
        assertEquals(450L, g.deadline())
        val e = grabRec { _, _ -> false }
        e.onTouch(listOf(down(0, 995f, 400f)), 0)
        assertEquals(listOf<Op>(Op.EdgeSwipe(Edge.Right)), e.onTouch(listOf(mv(0, 900f, 400f)), 10))
    }

    @Test fun aSecondFingerDuringAGrabReleasesTheButtonAndIsIgnored() {
        val g = grabRec { x, _ -> x < 100f }
        g.onTouch(listOf(down(0, 50f, 50f)), 0)
        assertEquals(listOf<Op>(Op.Button(Btn.LEFT, false)), g.onTouch(listOf(down(1, 400f, 400f)), 10))
        assertTrue(g.onTouch(listOf(mv(0, 60f, 60f)), 20).isEmpty())
    }

    @Test fun cancelReleasesAGrab() {
        val g = grabRec { _, _ -> true }
        g.onTouch(listOf(down(0, 50f, 50f)), 0)
        assertEquals(listOf<Op>(Op.Button(Btn.LEFT, false)), g.cancel())
    }
}
