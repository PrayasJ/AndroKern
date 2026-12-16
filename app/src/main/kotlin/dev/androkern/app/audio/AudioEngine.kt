package dev.androkern.app.audio

/** Everything the engine needs from the platform. Called only from the thread that runs [AudioEngine.step]. */
interface AudioOutput {
    /** Asks for audio focus; true when granted. */
    fun requestFocus(): Boolean
    fun abandonFocus()
    /** Creates the track. [capacityFrames] is its maximum size, [bufferFrames] the initial (adjustable) size. False on failure. */
    fun open(format: PcmFormat, capacityFrames: Int, bufferFrames: Int): Boolean
    fun play()
    fun pause()
    fun flush()
    fun close()
    fun setVolume(volume: Float)
    /** Blocking write of whole frames; returns the bytes accepted or a negative error. */
    fun write(buf: ByteArray, off: Int, len: Int): Int
    /** Cumulative underruns of the current track. */
    fun underruns(): Int
    fun setBufferFrames(frames: Int)
}

/** Counters for the diagnostics line. */
data class AudioStats(val state: AudioState, val underruns: Int, val bufferFrames: Int, val droppedFrames: Long, val queuedFrames: Int)

/**
 * Glue between the pipe reader, the platform events and the output thread, free of Android classes so it runs in unit tests
 * with a fake [AudioOutput]. Threads: the reader calls [onPipeData] and [onTick]; the focus listener calls [onFocusChange];
 * one writer thread loops on [step], which is the only place the [AudioOutput] is touched.
 */
class AudioEngine(private val settings: AudioSettings, private val clock: () -> Long) {
    private val fmt = settings.format
    private val sm = AudioStateMachine(settings)
    private val ring = PcmRing(fmt.frameBytes, fmt.msToFrames(settings.maxLatencyMs).coerceAtLeast(64))
    private val tuner = LatencyTuner(
        startFrames = fmt.msToFrames(settings.latencyMs).coerceAtLeast(32),
        maxFrames = fmt.msToFrames(settings.maxLatencyMs).coerceAtLeast(64),
        stepFrames = fmt.msToFrames(settings.latencyMs).coerceAtLeast(32) / 2 + 1,
    )
    private val lock = Object()
    private val work = ArrayDeque<AudioAction>()
    private var primed = false
    private var blockedUntilMs = 0L
    private var underrunsSeen = 0
    private val chunk = ByteArray(fmt.msToFrames(settings.maxLatencyMs).coerceAtLeast(64) * fmt.frameBytes)

    /** How long the reader may block in poll: -1 (forever) when idle. */
    fun pollTimeoutMs(): Int = synchronized(lock) { sm.pollTimeoutMs() }

    /** Called by the reader with each chunk read from the pipe (any length, not frame aligned). */
    fun onPipeData(buf: ByteArray, len: Int) {
        if (len <= 0) return
        val now = clock()
        synchronized(lock) {
            val audible = now >= blockedUntilMs && !isSilent(buf, len)
            work += sm.onData(now, audible)
            if (sm.state == AudioState.WAITING_FOCUS || sm.state == AudioState.PLAYING) ring.write(buf, 0, len)
            lock.notifyAll()
        }
    }

    fun onTick() = synchronized(lock) { work += sm.onTick(clock()); lock.notifyAll() }

    fun onFocusChange(change: FocusChange) = synchronized(lock) { work += sm.onFocusChange(change, clock()); lock.notifyAll() }

    /** Ends playback (the bridge is stopping). The pending Close/AbandonFocus still has to be run by [step]. */
    fun stop() = synchronized(lock) { work += sm.onStop(); lock.notifyAll() }

    fun stats(): AudioStats = synchronized(lock) { AudioStats(sm.state, underrunsSeen, tuner.frames, ring.droppedFrames, ring.frames) }

    /**
     * Runs one unit of work on the output: the next action, or one chunk of audio. Waits up to [waitMs] when there is
     * nothing to do (0 = do not wait). Returns false when it did nothing.
     */
    fun step(out: AudioOutput, waitMs: Long): Boolean {
        var action: AudioAction? = null
        var len = 0
        synchronized(lock) {
            if (work.isEmpty() && !chunkReady() && waitMs > 0) lock.wait(waitMs)
            if (work.isNotEmpty()) action = work.removeFirst()
            else if (chunkReady()) {
                val frames = minOf(ring.frames, (tuner.frames / 2).coerceAtLeast(16))
                len = ring.read(chunk, 0, frames)
                primed = true
            }
        }
        action?.let { run(it, out); return true }
        if (len == 0) return false
        val w = out.write(chunk, 0, len)
        if (w < 0) {
            // A broken track: end the session; the next audible data starts a fresh one (after a short back-off).
            synchronized(lock) { blockedUntilMs = clock() + OPEN_BACKOFF_MS; work += sm.onStop() }
            return true
        }
        out.underruns().let { total ->
            synchronized(lock) { underrunsSeen = total }
            tuner.onUnderruns(total)?.let(out::setBufferFrames)
        }
        return true
    }

    private fun chunkReady(): Boolean {
        if (sm.state != AudioState.PLAYING) return false
        return if (primed) ring.frames > 0 else ring.frames >= fmt.msToFrames(settings.prefillMs).coerceAtLeast(1)
    }

    private fun run(a: AudioAction, out: AudioOutput) {
        when (a) {
            AudioAction.RequestFocus -> {
                val granted = out.requestFocus()
                synchronized(lock) { work += sm.onFocusResult(granted, clock()); if (!granted) ring.clear(); lock.notifyAll() }
            }
            AudioAction.AbandonFocus -> out.abandonFocus()
            AudioAction.Open -> {
                tuner.reset(); primed = false; underrunsSeen = 0
                if (!out.open(fmt, ring.capacityFrames, tuner.frames)) {
                    synchronized(lock) { blockedUntilMs = clock() + OPEN_BACKOFF_MS; ring.clear(); work += sm.onStop() }
                }
            }
            AudioAction.Play -> { primed = false; out.play() }
            AudioAction.Pause -> { out.pause(); out.flush(); synchronized(lock) { ring.clear(); primed = false } }
            AudioAction.Close -> { out.close(); synchronized(lock) { ring.clear(); primed = false } }
            is AudioAction.SetVolume -> out.setVolume(a.volume)
        }
    }

    companion object {
        const val OPEN_BACKOFF_MS = 3000L

        /** True when every byte is zero (digital silence, for both S16 and float samples). */
        fun isSilent(buf: ByteArray, len: Int): Boolean {
            for (i in 0 until len) if (buf[i].toInt() != 0) return false
            return true
        }
    }
}
