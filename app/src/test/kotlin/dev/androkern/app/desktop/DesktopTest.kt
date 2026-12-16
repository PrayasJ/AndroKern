package dev.androkern.app.desktop

import android.view.KeyEvent
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyMapTest {
    @Test fun lettersFollowQwertyRowsNotTheAlphabet() {
        assertEquals(30, KeyMap.evdev(KeyEvent.KEYCODE_A)) // KEY_A
        assertEquals(16, KeyMap.evdev(KeyEvent.KEYCODE_Q)) // KEY_Q
        assertEquals(44, KeyMap.evdev(KeyEvent.KEYCODE_Z)) // KEY_Z
        assertEquals(50, KeyMap.evdev(KeyEvent.KEYCODE_M)) // KEY_M
        assertEquals(25, KeyMap.evdev(KeyEvent.KEYCODE_P)) // KEY_P
    }

    @Test fun digitsAndPunctuation() {
        assertEquals(2, KeyMap.evdev(KeyEvent.KEYCODE_1))
        assertEquals(10, KeyMap.evdev(KeyEvent.KEYCODE_9))
        assertEquals(11, KeyMap.evdev(KeyEvent.KEYCODE_0)) // zero comes after nine in evdev
        assertEquals(57, KeyMap.evdev(KeyEvent.KEYCODE_SPACE))
        assertEquals(28, KeyMap.evdev(KeyEvent.KEYCODE_ENTER))
        assertEquals(14, KeyMap.evdev(KeyEvent.KEYCODE_DEL)) // Android DEL is backspace
        assertEquals(111, KeyMap.evdev(KeyEvent.KEYCODE_FORWARD_DEL))
    }

    @Test fun modifiersArrowsAndFunctionKeys() {
        assertEquals(29, KeyMap.evdev(KeyEvent.KEYCODE_CTRL_LEFT))
        assertEquals(42, KeyMap.evdev(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertEquals(56, KeyMap.evdev(KeyEvent.KEYCODE_ALT_LEFT))
        assertEquals(125, KeyMap.evdev(KeyEvent.KEYCODE_META_LEFT))
        assertEquals(103, KeyMap.evdev(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(108, KeyMap.evdev(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(59, KeyMap.evdev(KeyEvent.KEYCODE_F1))
        assertEquals(68, KeyMap.evdev(KeyEvent.KEYCODE_F10))
        assertEquals(87, KeyMap.evdev(KeyEvent.KEYCODE_F11))
        assertEquals(88, KeyMap.evdev(KeyEvent.KEYCODE_F12))
    }

    @Test fun numpad() {
        assertEquals(82, KeyMap.evdev(KeyEvent.KEYCODE_NUMPAD_0))
        assertEquals(79, KeyMap.evdev(KeyEvent.KEYCODE_NUMPAD_1))
        assertEquals(73, KeyMap.evdev(KeyEvent.KEYCODE_NUMPAD_9))
        assertEquals(96, KeyMap.evdev(KeyEvent.KEYCODE_NUMPAD_ENTER))
    }

    @Test fun noTwoAndroidKeysShareAnEvdevCodeExceptByDesign() {
        val seen = HashMap<Int, Int>()
        for (k in 0..320) { val e = KeyMap.evdev(k) ?: continue; assertNull(seen.put(e, k), "evdev $e mapped twice") }
    }

    @Test fun systemKeysStayWithAndroid() {
        assertTrue(KeyMap.isSystemKey(KeyEvent.KEYCODE_BACK))
        assertTrue(KeyMap.isSystemKey(KeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(KeyMap.isSystemKey(KeyEvent.KEYCODE_A))
        assertNull(KeyMap.evdev(KeyEvent.KEYCODE_BACK))
    }
}

class TouchMapTest {
    private fun ops(action: Int, index: Int, vararg p: Triple<Int, Float, Float>) =
        TouchMap.ops(action, index, IntArray(p.size) { p[it].first }, FloatArray(p.size) { p[it].second }, FloatArray(p.size) { p[it].third })

    @Test fun firstFingerDownAndUp() {
        assertEquals(listOf(TouchOp(0, 7, 10f, 20f)), ops(0, 0, Triple(7, 10f, 20f)))
        assertEquals(listOf(TouchOp(1, 7, 10f, 20f)), ops(1, 0, Triple(7, 10f, 20f)))
    }

    @Test fun secondFingerUsesItsOwnIdFromTheActionIndex() {
        // ACTION_POINTER_DOWN = 5 | (index shl 8); the masked action is what counts.
        val a = 5 or (1 shl 8)
        assertEquals(listOf(TouchOp(0, 3, 5f, 6f)), ops(a, 1, Triple(0, 1f, 2f), Triple(3, 5f, 6f)))
        val u = 6 or (0 shl 8)
        assertEquals(listOf(TouchOp(1, 0, 1f, 2f)), ops(u, 0, Triple(0, 1f, 2f), Triple(3, 5f, 6f)))
    }

    @Test fun moveReportsEveryPointerAndCancelEndsAll() {
        val m = ops(2, 0, Triple(0, 1f, 2f), Triple(3, 5f, 6f))
        assertEquals(listOf(TouchOp(2, 0, 1f, 2f), TouchOp(2, 3, 5f, 6f)), m)
        assertEquals(listOf(3, 3), ops(3, 0, Triple(0, 1f, 2f), Triple(3, 5f, 6f)).map { it.action })
    }

    @Test fun otherActionsAreIgnored() { assertTrue(ops(7, 0, Triple(0, 1f, 2f)).isEmpty()) } // ACTION_HOVER_MOVE
}

class DesktopRunnerTest {
    private class FakeHost(var ok: Boolean = true) : CompositorApi {
        var started = 0; var stopped = 0
        override fun start(socketDir: File): Boolean { started++; return ok }
        override fun stop() { stopped++ }
        override fun stats() = "60 fps"
    }

    private class FakeProcess : Process() {
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = InputStream.nullInputStream()
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() {}
    }

    private class FakeGuest(val fail: Boolean = false) : GuestDesktop {
        var stops = 0
        override fun start(): Process = if (fail) throw IllegalStateException("no session script") else FakeProcess()
        override fun stop() { stops++ }
    }

    private fun runner(host: FakeHost) = DesktopRunner(host, background = { it() }, watcher = { /* exits are driven by hand */ })
    private val dir = File("/tmp/x")

    @Test fun startsCompositorThenGuestAndRuns() {
        val host = FakeHost(); val r = runner(host); val g = FakeGuest()
        r.start(dir) { g }
        assertEquals(DesktopState.Running, r.state.value)
        assertEquals(1, host.started)
    }

    @Test fun compositorFailureIsReportedAndNoGuestStarts() {
        val host = FakeHost(ok = false); val r = runner(host); var guestMade = false
        r.start(dir) { guestMade = true; FakeGuest() }
        assertIs<DesktopState.Failed>(r.state.value)
        assertFalse(guestMade)
    }

    @Test fun guestFailureStopsTheCompositorAndShowsTheMessage() {
        val host = FakeHost(); val r = runner(host)
        r.start(dir) { FakeGuest(fail = true) }
        assertEquals(DesktopState.Failed("no session script"), r.state.value)
        assertEquals(1, host.stopped)
    }

    @Test fun stopFromRunningStopsBothAndIsIdempotent() {
        val host = FakeHost(); val r = runner(host); val g = FakeGuest()
        r.start(dir) { g }
        r.stop(); r.stop()
        assertEquals(DesktopState.Stopped, r.state.value)
        assertEquals(1, g.stops)
    }

    @Test fun startWhileRunningDoesNothing() {
        val host = FakeHost(); val r = runner(host)
        r.start(dir) { FakeGuest() }; r.start(dir) { FakeGuest() }
        assertEquals(1, host.started)
    }

    @Test fun aSessionThatEndsOnItsOwnFailsAndCleansUp() {
        val host = FakeHost(); val r = runner(host); val g = FakeGuest()
        r.start(dir) { g }
        r.onGuestExit(r.generation(), 139)
        assertEquals(DesktopState.Failed("The desktop session ended (exit code 139)."), r.state.value)
        assertEquals(1, g.stops); assertEquals(1, host.stopped)
    }

    @Test fun anExitAfterAStopIsIgnored() {
        val r = runner(FakeHost()); r.start(dir) { FakeGuest() }
        val gen = r.generation(); r.stop()
        r.onGuestExit(gen, 1)
        assertEquals(DesktopState.Stopped, r.state.value)
    }

    @Test fun retryAfterFailureStartsAgain() {
        val host = FakeHost(ok = false); val r = runner(host)
        r.start(dir) { FakeGuest() }
        host.ok = true
        r.start(dir) { FakeGuest() }
        assertEquals(DesktopState.Running, r.state.value)
        assertEquals(2, host.started)
    }

    @Test fun stoppedWhileStartingDiscardsTheLateGuest() {
        val host = FakeHost(); val pending = ArrayList<() -> Unit>()
        val r = DesktopRunner(host, background = { pending += it }, watcher = {})
        val g = FakeGuest()
        r.start(dir) { g }
        assertEquals(DesktopState.Starting, r.state.value)
        r.stop()
        pending.forEach { it() } // the start finishes after the stop
        assertEquals(DesktopState.Stopped, r.state.value)
        assertEquals(1, g.stops)
    }

    @Test fun dismissingAFailureReturnsToStopped() {
        val r = runner(FakeHost(ok = false)); r.start(dir) { FakeGuest() }
        r.dismissFailure()
        assertEquals(DesktopState.Stopped, r.state.value)
    }
}

class WindowManagerChoiceTest {
    @Test fun innerIsTheDefaultAndNestedTheFallbackForUnknownValues() {
        assertEquals(WmChoice.INNER, WmChoice.resolve(null, null))
        assertEquals(WmChoice.INNER, WmChoice.resolve("", "  "))
        assertEquals(WmChoice.NESTED, WmChoice.resolve(null, "nested"))
        assertEquals(WmChoice.NESTED, WmChoice.resolve("bogus", "inner"), "an unrecognised env value does not fall through to the file")
    }

    @Test fun envWinsOverTheDebugFile() {
        assertEquals(WmChoice.INNER, WmChoice.resolve("inner", "nested"))
        assertEquals(WmChoice.NESTED, WmChoice.resolve("nested", "inner"))
        assertEquals(WmChoice.INNER, WmChoice.resolve(null, " Inner\n"))
    }
}

class EnvSnapshotTest {
    private fun snap(ime: Int = 0, hinge: IntArray = intArrayOf(0, 0, 0, 0)) = EnvSnapshot(0, 0, 0, 0, 0, ime, false, false, WinMode.FULLSCREEN, hinge = hinge)

    @Test fun windowModeFollowsTheActivity() {
        assertEquals(WinMode.FULLSCREEN, EnvSnapshot.windowMode(false, false))
        assertEquals(WinMode.SPLIT_SCREEN, EnvSnapshot.windowMode(false, true))
        assertEquals(WinMode.PICTURE_IN_PICTURE, EnvSnapshot.windowMode(true, true))
    }

    @Test fun imeHeightOnlyWhileVisible() {
        assertEquals(0, EnvSnapshot.imeHeight(false, 900))
        assertEquals(900, EnvSnapshot.imeHeight(true, 900))
        assertEquals(0, EnvSnapshot.imeHeight(true, -3))
    }

    @Test fun equalSnapshotsAreNotResent() {
        assertEquals(snap(100), snap(100))
        assertEquals(snap(100, intArrayOf(1, 2, 3, 4)), snap(100, intArrayOf(1, 2, 3, 4)))
        assertFalse(snap(100) == snap(101))
        assertFalse(snap(0, intArrayOf(1, 2, 3, 4)) == snap(0))
    }

    @Test fun codesMatchTheNativeContract() {
        assertEquals(listOf(0, 1, 2, 3), WinMode.values().map { it.code })
        assertEquals(listOf(0, 1, 2), FoldPosture.values().map { it.code })
        assertEquals(listOf(0, 1, 2, 3, 4, 5), WmAction.values().map { it.code })
    }
}

class ClipboardTest {
    private class FakePort : ClipboardPort {
        var text: String? = null
        var reads = 0
        val writes = mutableListOf<Pair<String, Boolean>>()
        var onChange: (() -> Unit)? = null
        override fun readText(): String? { reads++; return text }
        var accept = true
        override fun writeText(text: String, sensitive: Boolean): Boolean {
            if (!accept) return false
            writes += text to sensitive; this.text = text; onChange?.invoke(); return true
        }
        override fun listen(onChange: (() -> Unit)?) { this.onChange = onChange }
    }

    private fun rig(): Triple<FakePort, MutableList<String>, ClipboardBridge> {
        val port = FakePort()
        val sent = mutableListOf<String>()
        return Triple(port, sent, ClipboardBridge(port, ClipboardSink { sent += it }, runOnMain = { it() }))
    }

    @Test fun neverReadsUntilTheDesktopHasFocus() {
        val (port, sent, b) = rig()
        port.text = "hello"
        assertEquals(0, port.reads)
        assertTrue(sent.isEmpty())
        b.onFocus(true)
        assertEquals(1, port.reads)
        assertEquals(listOf("hello"), sent)
    }

    @Test fun noReadsAndNoListenerAfterFocusIsLost() {
        val (port, sent, b) = rig()
        b.onFocus(true)
        b.onFocus(false)
        val reads = port.reads
        port.text = "late"
        port.onChange?.invoke()
        assertEquals(reads, port.reads)
        assertTrue(sent.isEmpty())
        assertNull(port.onChange)
    }

    @Test fun changesWhileFocusedAreForwardedOnceAndDeduplicated() {
        val (port, sent, b) = rig()
        b.onFocus(true)
        port.text = "a"; port.onChange?.invoke()
        port.onChange?.invoke() // same value again
        b.onFocus(false); b.onFocus(true) // refocus with an unchanged clipboard
        port.text = "b"; port.onChange?.invoke()
        assertEquals(listOf("a", "b"), sent)
    }

    @Test fun guestTextIsWrittenOnceAndNotBouncedBack() {
        val (port, sent, b) = rig()
        b.onFocus(true)
        b.onGuestText("from guest", false)
        assertEquals(listOf("from guest" to false), port.writes)
        assertTrue(sent.isEmpty(), "our own write fires the change listener but is not sent back")
        b.onFocus(false); b.onFocus(true)
        assertTrue(sent.isEmpty())
    }

    @Test fun copyingTheSameGuestTextAgainIsWrittenAgain() {
        val (port, sent, b) = rig()
        b.onFocus(true)
        b.onGuestText("again", false)
        port.text = null // Android cleared the clip (auto-clear) or another app replaced it
        b.onGuestText("again", false)
        assertEquals(2, port.writes.size)
        assertTrue(sent.isEmpty())
    }

    @Test fun aClearedAndroidClipForgetsTheRememberedValue() {
        val (port, sent, b) = rig()
        b.onFocus(true)
        port.text = "x"; port.onChange?.invoke()
        port.text = ""; port.onChange?.invoke() // cleared
        port.text = "x"; port.onChange?.invoke() // copied again: a real change
        assertEquals(listOf("x", "x"), sent)
    }

    @Test fun anUnreadableClipboardChangesNothing() {
        val (port, sent, b) = rig()
        b.onFocus(true)
        port.text = "x"; port.onChange?.invoke()
        port.text = null; port.onChange?.invoke() // access denied
        port.text = "x"; port.onChange?.invoke()
        assertEquals(listOf("x"), sent)
    }

    @Test fun aRejectedWriteIsRetriedOnTheNextCopy() {
        val (port, _, b) = rig()
        port.accept = false
        b.onGuestText("bg", false)
        assertTrue(port.writes.isEmpty())
        port.accept = true
        b.onGuestText("bg", false)
        assertEquals(listOf("bg" to false), port.writes)
    }

    @Test fun sensitiveFlagIsPassedToTheWriter() {
        val (port, _, b) = rig()
        b.onGuestText("secret", true)
        assertEquals(listOf("secret" to true), port.writes)
    }

    @Test fun sizeCapIsInUtf8BytesAndNothingIsTruncated() {
        val p = ClipboardPolicy(maxBytes = 10)
        assertEquals("1234567890", p.fromAndroid("1234567890"))
        assertNull(p.fromAndroid("12345678901"))
        assertNull(p.fromAndroid("ééééée")) // 12 bytes
        assertEquals("ééééé", p.fromAndroid("ééééé")) // exactly 10
        assertFalse(p.fromGuest("x".repeat(11)))
        assertFalse(p.fromGuest(""))
        assertNull(p.fromAndroid(null))
        assertNull(p.fromAndroid(""))
    }
}
