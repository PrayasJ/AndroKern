package dev.androkern.app.audio

/** Sample format of the PCM stream the guest writes (must match the PipeWire drop-in, `runtime/session/androkern-audio.conf`). */
enum class SampleFormat(val key: String, val bytes: Int) {
    S16LE("s16le", 2), F32LE("f32le", 4);

    companion object { fun of(key: String?): SampleFormat? = values().firstOrNull { it.key == key?.trim()?.lowercase() } }
}

/** The stream layout: raw interleaved little-endian PCM, no header, no framing. */
data class PcmFormat(val rate: Int, val channels: Int, val format: SampleFormat) {
    val frameBytes: Int get() = channels * format.bytes
    fun framesToMs(frames: Int): Int = (frames.toLong() * 1000 / rate).toInt()
    fun msToFrames(ms: Int): Int = (ms.toLong() * rate / 1000).toInt()
    fun bytesToFrames(bytes: Int): Int = bytes / frameBytes
}

/**
 * Tuning knobs, read from `files/androkern-audio.conf` (key=value lines, `#` comments); anything missing or out of
 * range falls back to the default so a typo can never disable audio by accident. All times in milliseconds.
 */
data class AudioSettings(
    /** Off: no pipe is read and no track is ever created. */
    val enabled: Boolean = true,
    val format: PcmFormat = PcmFormat(48000, 2, SampleFormat.S16LE),
    /** Initial AudioTrack buffer. Lower is more responsive and more likely to underrun; underruns grow it up to [maxLatencyMs]. */
    val latencyMs: Int = 40,
    /** Upper bound for the adaptive buffer and for audio queued in the app. Beyond it the oldest audio is dropped (clock drift, stalls). */
    val maxLatencyMs: Int = 200,
    /** Audio gathered before a track starts playing (avoids an instant underrun). */
    val prefillMs: Int = 20,
    /** No audible data for this long: release the track and the audio focus. */
    val idleMs: Int = 1500,
    /** Volume factor while another app asks us to duck. */
    val duckVolume: Float = 0.25f,
    /** How soon after a permanent focus loss new audio asks for focus again. */
    val focusRetryMs: Int = 3000,
    /** Android performance mode: `low_latency`, `none` or `power_saving`. */
    val performance: String = "low_latency",
) {
    companion object {
        fun parse(text: String?): AudioSettings {
            val kv = HashMap<String, String>()
            text?.lineSequence()?.forEach { raw ->
                val line = raw.substringBefore('#').trim()
                val i = line.indexOf('=')
                if (i > 0) kv[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }
            val d = AudioSettings()
            fun int(k: String, def: Int, lo: Int, hi: Int) = kv[k]?.toIntOrNull()?.takeIf { it in lo..hi } ?: def
            val rate = int("rate", d.format.rate, 8000, 192000)
            val channels = int("channels", d.format.channels, 1, 2)
            val fmt = SampleFormat.of(kv["format"]) ?: d.format.format
            val latency = int("latency_ms", d.latencyMs, 5, 1000)
            val max = int("max_latency_ms", d.maxLatencyMs, 20, 5000).coerceAtLeast(latency)
            return AudioSettings(
                enabled = kv["enabled"]?.let { it != "0" && !it.equals("false", true) && !it.equals("off", true) } ?: d.enabled,
                format = PcmFormat(rate, channels, fmt),
                latencyMs = latency,
                maxLatencyMs = max,
                prefillMs = int("prefill_ms", d.prefillMs, 0, 1000).coerceAtMost(max),
                idleMs = int("idle_ms", d.idleMs, 200, 60000),
                duckVolume = kv["duck_volume"]?.toFloatOrNull()?.takeIf { it in 0f..1f } ?: d.duckVolume,
                focusRetryMs = int("focus_retry_ms", d.focusRetryMs, 200, 60000),
                performance = kv["performance"]?.lowercase()?.takeIf { it in setOf("low_latency", "none", "power_saving") } ?: d.performance,
            )
        }
    }
}
