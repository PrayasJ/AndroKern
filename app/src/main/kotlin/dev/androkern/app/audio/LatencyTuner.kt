package dev.androkern.app.audio

/**
 * Adaptive output buffer. Starts at the configured size; every time the output reports new underruns the buffer grows by
 * [stepFrames] (up to [maxFrames]), so a device that cannot sustain the low setting settles at a working one instead of
 * crackling forever. It never shrinks while playing (a shrink would cause the very glitch it avoids); each new track starts
 * again from the configured size.
 */
class LatencyTuner(private val startFrames: Int, private val maxFrames: Int, private val stepFrames: Int) {
    var frames = startFrames.coerceAtMost(maxFrames)
        private set
    private var lastUnderruns = 0

    /** Reports the output's cumulative underrun count; returns the new buffer size when it changed, else null. */
    fun onUnderruns(total: Int): Int? {
        val grew = total > lastUnderruns
        lastUnderruns = total
        if (!grew || frames >= maxFrames) return null
        frames = (frames + stepFrames).coerceAtMost(maxFrames)
        return frames
    }

    fun reset() { frames = startFrames.coerceAtMost(maxFrames); lastUnderruns = 0 }
}
