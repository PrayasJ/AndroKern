package dev.androkern.app.audio

/**
 * Byte queue for interleaved PCM that only ever hands out whole frames. Not thread-safe (the engine holds a lock).
 *
 * Overflow policy: when more than [capacityFrames] are queued, the OLDEST frames are dropped down to [trimToFrames], so
 * latency is bounded instead of growing without limit when the consumer is slower than the producer (clock drift, a stalled
 * output). Dropping to a lower mark rather than by one frame keeps the glitches rare instead of continuous.
 */
class PcmRing(private val frameBytes: Int, val capacityFrames: Int, val trimToFrames: Int = capacityFrames / 2) {
    init { require(frameBytes > 0 && capacityFrames > 0 && trimToFrames in 0..capacityFrames) }

    // Twice the logical capacity: a write may overshoot before the trim runs.
    private val buf = ByteArray(2 * capacityFrames * frameBytes + frameBytes)
    private var head = 0
    private var size = 0
    /** Frames discarded by the overflow policy since creation. */
    var droppedFrames = 0L
        private set

    val frames: Int get() = size / frameBytes
    val isEmpty: Boolean get() = size < frameBytes

    /** Appends [len] bytes (any length: a frame split across writes is completed by the next one). */
    fun write(src: ByteArray, off: Int, len: Int) {
        var o = off
        var left = len
        while (left > 0) {
            val room = buf.size - size
            if (room == 0) { dropFrames(maxOf(1, frames - trimToFrames)); continue }
            val n = minOf(left, room)
            val tail = (head + size) % buf.size
            val first = minOf(n, buf.size - tail)
            System.arraycopy(src, o, buf, tail, first)
            if (n > first) System.arraycopy(src, o + first, buf, 0, n - first)
            size += n; o += n; left -= n
            if (frames > capacityFrames) dropFrames(frames - trimToFrames)
        }
    }

    /** Copies up to [maxFrames] whole frames into [dst] at [off]; returns the number of bytes copied. */
    fun read(dst: ByteArray, off: Int, maxFrames: Int): Int {
        val n = minOf(maxFrames, frames) * frameBytes
        val first = minOf(n, buf.size - head)
        System.arraycopy(buf, head, dst, off, first)
        if (n > first) System.arraycopy(buf, 0, dst, off + first, n - first)
        head = (head + n) % buf.size
        size -= n
        return n
    }

    private fun dropFrames(n: Int) {
        val bytes = minOf(n, frames) * frameBytes
        head = (head + bytes) % buf.size
        size -= bytes
        droppedFrames += bytes / frameBytes
    }

    fun clear() { head = 0; size = 0 }
}
