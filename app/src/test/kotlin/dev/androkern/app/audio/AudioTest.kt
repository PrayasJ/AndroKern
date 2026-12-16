package dev.androkern.app.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcmRingTest {
    private fun bytes(range: IntRange) = ByteArray(range.count()) { (range.first + it).toByte() }

    @Test fun `hands out whole frames only and completes a split frame`() {
        val r = PcmRing(frameBytes = 4, capacityFrames = 100)
        r.write(bytes(0..5), 0, 6) // 1 frame + 2 bytes
        assertEquals(1, r.frames)
        val out = ByteArray(16)
        assertEquals(4, r.read(out, 0, 10))
        assertContentEquals(bytes(0..3), out.copyOf(4))
        r.write(bytes(6..7), 0, 2) // completes frame 2 (bytes 4..7)
        assertEquals(1, r.frames)
        assertEquals(4, r.read(out, 0, 10))
        assertContentEquals(bytes(4..7), out.copyOf(4))
        assertTrue(r.isEmpty)
    }

    @Test fun `wraps around and keeps order`() {
        val r = PcmRing(2, 50)
        val out = ByteArray(40)
        var next = 0
        repeat(200) {
            val data = ByteArray(14) { (next + it).toByte() }
            r.write(data, 0, 14)
            assertEquals(14, r.read(out, 0, 7))
            assertContentEquals(data, out.copyOf(14))
            next += 14
        }
        assertEquals(0L, r.droppedFrames)
    }

    @Test fun `overflow drops the oldest frames down to the trim mark`() {
        val r = PcmRing(frameBytes = 2, capacityFrames = 10, trimToFrames = 4)
        val data = ByteArray(24) { it.toByte() } // 12 frames > capacity
        r.write(data, 0, data.size)
        assertEquals(4, r.frames)
        assertEquals(8L, r.droppedFrames)
        val out = ByteArray(8)
        r.read(out, 0, 4)
        assertContentEquals(data.copyOfRange(16, 24), out) // the newest 4 frames survive
    }

    @Test fun `a write larger than the whole buffer keeps the newest audio and alignment`() {
        val r = PcmRing(4, 8, 4)
        val data = ByteArray(4 * 1000) { (it / 4).toByte() } // frame i holds byte value i%256
        r.write(data, 0, data.size)
        assertTrue(r.frames in 1..8)
        val out = ByteArray(4)
        r.read(out, 0, 1)
        assertTrue(out.all { it == out[0] }) // frame aligned: all four bytes belong to one frame
    }

    @Test fun `clear empties it`() {
        val r = PcmRing(4, 10); r.write(ByteArray(12), 0, 12); r.clear()
        assertEquals(0, r.frames)
    }
}

class AudioSettingsTest {
    @Test fun `defaults for missing or empty input`() {
        assertEquals(AudioSettings(), AudioSettings.parse(null))
        assertEquals(AudioSettings(), AudioSettings.parse("# nothing\n\n"))
    }

    @Test fun `reads valid values and ignores comments`() {
        val s = AudioSettings.parse("latency_ms = 20  # snappy\nmax_latency_ms=300\nformat=f32le\nchannels=1\nrate=44100\nperformance=none\nenabled=0\nduck_volume=0.5")
        assertEquals(20, s.latencyMs); assertEquals(300, s.maxLatencyMs)
        assertEquals(PcmFormat(44100, 1, SampleFormat.F32LE), s.format)
        assertEquals("none", s.performance); assertFalse(s.enabled); assertEquals(0.5f, s.duckVolume)
    }

    @Test fun `bad values fall back and the maximum never drops below the latency`() {
        val s = AudioSettings.parse("latency_ms=abc\nrate=5\nchannels=7\nformat=mp3\nperformance=turbo\nduck_volume=3")
        assertEquals(AudioSettings(), s)
        val t = AudioSettings.parse("latency_ms=500\nmax_latency_ms=100")
        assertEquals(500, t.maxLatencyMs)
    }

    @Test fun `frame arithmetic`() {
        val f = PcmFormat(48000, 2, SampleFormat.S16LE)
        assertEquals(4, f.frameBytes); assertEquals(480, f.msToFrames(10)); assertEquals(10, f.framesToMs(480))
        assertEquals(1, PcmFormat(48000, 1, SampleFormat.S16LE).frameBytes - 1)
        assertEquals(8, PcmFormat(48000, 2, SampleFormat.F32LE).frameBytes)
    }
}

class LatencyTunerTest {
    @Test fun `grows on new underruns up to the maximum and never shrinks`() {
        val t = LatencyTuner(startFrames = 1000, maxFrames = 1500, stepFrames = 300)
        assertNull(t.onUnderruns(0))
        assertEquals(1300, t.onUnderruns(1))
        assertNull(t.onUnderruns(1)) // no new underrun
        assertEquals(1500, t.onUnderruns(5)) // clamped
        assertNull(t.onUnderruns(9)) // at the cap
        assertEquals(1500, t.frames)
        t.reset(); assertEquals(1000, t.frames)
    }
}

class OwnerSetTest {
    @Test fun `first and last owner`() {
        val o = OwnerSet()
        assertTrue(o.add("desktop")); assertFalse(o.add("terminal")); assertFalse(o.add("terminal"))
        assertFalse(o.remove("desktop")); assertFalse(o.remove("desktop"))
        assertTrue(o.remove("terminal")); assertTrue(o.isEmpty)
    }
}

class AudioStateMachineTest {
    private val s = AudioSettings(idleMs = 1000, focusRetryMs = 2000, duckVolume = 0.2f)
    private fun playing(sm: AudioStateMachine, t: Long = 0): Unit {
        assertEquals(listOf(AudioAction.RequestFocus), sm.onData(t, true))
        assertEquals(listOf(AudioAction.Open, AudioAction.Play), sm.onFocusResult(true, t))
    }

    @Test fun `idle sleeps forever and silence never starts playback`() {
        val sm = AudioStateMachine(s)
        assertEquals(-1, sm.pollTimeoutMs())
        assertEquals(emptyList(), sm.onData(0, false))
        assertEquals(AudioState.IDLE, sm.state)
        assertEquals(emptyList(), sm.onTick(10_000))
    }

    @Test fun `audible data opens focus then the track and plays`() {
        val sm = AudioStateMachine(s)
        playing(sm)
        assertEquals(AudioState.PLAYING, sm.state)
        assertEquals(AudioStateMachine.TICK_MS, sm.pollTimeoutMs())
        assertEquals(emptyList(), sm.onData(10, true))
    }

    @Test fun `silence releases track and focus after the idle timeout`() {
        val sm = AudioStateMachine(s)
        playing(sm)
        sm.onData(500, false)
        assertEquals(emptyList(), sm.onTick(900))
        sm.onData(1200, true) // audible again keeps it alive
        assertEquals(emptyList(), sm.onTick(2000))
        assertEquals(listOf(AudioAction.Close, AudioAction.AbandonFocus), sm.onTick(2300))
        assertEquals(AudioState.IDLE, sm.state)
        assertEquals(-1, sm.pollTimeoutMs())
    }

    @Test fun `transient loss pauses and drops data, gain resumes`() {
        val sm = AudioStateMachine(s)
        playing(sm)
        assertEquals(listOf(AudioAction.Pause), sm.onFocusChange(FocusChange.LOSS_TRANSIENT, 100))
        assertTrue(sm.discarding)
        assertEquals(emptyList(), sm.onData(200, true)) // no re-request on a transient loss
        assertEquals(listOf(AudioAction.SetVolume(1f), AudioAction.Play), sm.onFocusChange(FocusChange.GAIN, 300))
        assertEquals(AudioState.PLAYING, sm.state); assertFalse(sm.discarding)
    }

    @Test fun `permanent loss abandons focus and retries only after the delay with real sound`() {
        val sm = AudioStateMachine(s)
        playing(sm)
        assertEquals(listOf(AudioAction.Pause, AudioAction.AbandonFocus), sm.onFocusChange(FocusChange.LOSS, 100))
        assertEquals(emptyList(), sm.onData(1000, true))
        assertEquals(emptyList(), sm.onData(2500, false)) // silence never asks
        assertEquals(listOf(AudioAction.RequestFocus), sm.onData(2200, true))
        assertEquals(listOf(AudioAction.Play), sm.onFocusResult(true, 2200)) // the paused track is reused
        assertEquals(AudioState.PLAYING, sm.state)
    }

    @Test fun `denied focus pauses and retries later`() {
        val sm = AudioStateMachine(s)
        assertEquals(listOf(AudioAction.RequestFocus), sm.onData(0, true))
        assertEquals(emptyList(), sm.onFocusResult(false, 0))
        assertEquals(AudioState.PAUSED, sm.state)
        assertEquals(emptyList(), sm.onData(500, true))
        assertEquals(listOf(AudioAction.RequestFocus), sm.onData(2500, true))
        assertEquals(listOf(AudioAction.Open, AudioAction.Play), sm.onFocusResult(true, 2500))
    }

    @Test fun `duck lowers the volume and gain restores it`() {
        val sm = AudioStateMachine(s)
        playing(sm)
        assertEquals(listOf(AudioAction.SetVolume(0.2f)), sm.onFocusChange(FocusChange.LOSS_TRANSIENT_CAN_DUCK, 10))
        assertEquals(AudioState.PLAYING, sm.state)
        assertEquals(listOf(AudioAction.SetVolume(1f)), sm.onFocusChange(FocusChange.GAIN, 20))
    }

    @Test fun `stop tears down from any state and focus events while idle are ignored`() {
        val sm = AudioStateMachine(s)
        assertEquals(emptyList(), sm.onFocusChange(FocusChange.LOSS, 0))
        assertEquals(emptyList(), sm.onStop())
        playing(sm)
        assertEquals(listOf(AudioAction.Close, AudioAction.AbandonFocus), sm.onStop())
        assertEquals(AudioState.IDLE, sm.state)
    }

    @Test fun `a transient loss that ends in a stop abandons focus`() {
        val sm = AudioStateMachine(s)
        playing(sm)
        sm.onFocusChange(FocusChange.LOSS_TRANSIENT, 5)
        assertEquals(listOf(AudioAction.Close, AudioAction.AbandonFocus), sm.onTick(5000))
    }
}

/** Records every call so the engine's behaviour can be asserted without Android. */
class FakeOutput(var focusGranted: Boolean = true, var openOk: Boolean = true) : AudioOutput {
    val log = ArrayList<String>()
    val written = java.io.ByteArrayOutputStream()
    var underrunCount = 0
    var lastBuffer = 0
    override fun requestFocus(): Boolean { log += "focus?"; return focusGranted }
    override fun abandonFocus() { log += "abandon" }
    override fun open(format: PcmFormat, capacityFrames: Int, bufferFrames: Int): Boolean { log += "open"; lastBuffer = bufferFrames; return openOk }
    override fun play() { log += "play" }
    override fun pause() { log += "pause" }
    override fun flush() { log += "flush" }
    override fun close() { log += "close" }
    override fun setVolume(volume: Float) { log += "vol=$volume" }
    override fun write(buf: ByteArray, off: Int, len: Int): Int { written.write(buf, off, len); return len }
    override fun underruns() = underrunCount
    override fun setBufferFrames(frames: Int) { lastBuffer = frames; log += "buf=$frames" }
}

class AudioEngineTest {
    private var now = 0L
    private val settings = AudioSettings(latencyMs = 40, maxLatencyMs = 100, prefillMs = 20, idleMs = 1000)
    private val engine = AudioEngine(settings, { now })
    private val out = FakeOutput()
    private fun loud(frames: Int) = ByteArray(frames * 4) { 1 }
    private fun pump() { while (engine.step(out, 0)) { } }

    @Test fun `silence alone does nothing`() {
        engine.onPipeData(ByteArray(4096), 4096); pump()
        assertEquals(emptyList(), out.log)
    }

    @Test fun `sound waits for prefill then plays everything in order`() {
        engine.onPipeData(loud(100), 400); pump() // 100 frames < 20 ms prefill (960)
        assertEquals(listOf("focus?", "open", "play"), out.log)
        assertEquals(0, out.written.size())
        engine.onPipeData(loud(900), 3600); pump()
        assertEquals(1000 * 4, out.written.size())
    }

    @Test fun `denied focus drops audio and never opens a track`() {
        out.focusGranted = false
        engine.onPipeData(loud(2000), 8000); pump()
        assertEquals(listOf("focus?"), out.log)
        assertEquals(0, out.written.size())
        assertEquals(AudioState.PAUSED, engine.stats().state)
        assertEquals(0, engine.stats().queuedFrames)
    }

    @Test fun `underruns grow the buffer and are reported`() {
        engine.onPipeData(loud(2000), 8000); pump()
        val start = out.lastBuffer
        out.underrunCount = 2
        engine.onPipeData(loud(2000), 8000); pump()
        assertTrue(out.lastBuffer > start)
        assertTrue(out.lastBuffer <= 4800)
        assertEquals(2, engine.stats().underruns)
    }

    @Test fun `focus loss pauses flushes and discards queued sound`() {
        engine.onPipeData(loud(2000), 8000); pump()
        engine.onFocusChange(FocusChange.LOSS_TRANSIENT); pump()
        assertTrue(out.log.takeLast(2) == listOf("pause", "flush"))
        val before = out.written.size()
        engine.onPipeData(loud(2000), 8000); pump()
        assertEquals(before, out.written.size())
        engine.onFocusChange(FocusChange.GAIN); pump()
        assertEquals("play", out.log.last())
        engine.onPipeData(loud(2000), 8000); pump()
        assertTrue(out.written.size() > before)
    }

    @Test fun `idle timeout closes the track and the reader may sleep again`() {
        engine.onPipeData(loud(2000), 8000); pump()
        now = 5000; engine.onTick(); pump()
        assertEquals(listOf("close", "abandon"), out.log.takeLast(2))
        assertEquals(-1, engine.pollTimeoutMs())
    }

    @Test fun `a track that fails to open backs off instead of retrying at the data rate`() {
        out.openOk = false
        engine.onPipeData(loud(2000), 8000); pump()
        assertEquals(AudioState.IDLE, engine.stats().state)
        val opens = out.log.count { it == "open" }
        now = 1000
        engine.onPipeData(loud(2000), 8000); pump()
        assertEquals(opens, out.log.count { it == "open" }) // blocked for the back-off
        now = 4000; out.openOk = true
        engine.onPipeData(loud(2000), 8000); pump()
        assertEquals(opens + 1, out.log.count { it == "open" })
    }

    @Test fun `stop releases everything`() {
        engine.onPipeData(loud(2000), 8000); pump()
        engine.stop(); pump()
        assertEquals(listOf("close", "abandon"), out.log.takeLast(2))
    }

    @Test fun `a stalled output drops the oldest audio instead of growing latency`() {
        engine.onPipeData(loud(2000), 8000) // no pump: the writer is stuck
        repeat(20) { engine.onPipeData(loud(2000), 8000) }
        assertTrue(engine.stats().queuedFrames <= 4800)
        assertTrue(engine.stats().droppedFrames > 0)
    }
}
