package dev.androkern.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import java.nio.ByteBuffer

/**
 * [AudioOutput] on Android's AudioTrack (stream usage MEDIA, so the hardware volume keys and the media volume slider
 * control it) plus audio focus. AudioTrack in `PERFORMANCE_MODE_LOW_LATENCY` is served by the same fast mixer path as
 * AAudio, so no NDK code is needed. Only the engine's writer thread calls this; focus callbacks go back through [onFocus].
 */
class AudioTrackOutput(
    context: Context,
    private val settings: AudioSettings,
    private val onFocus: (FocusChange) -> Unit,
) : AudioOutput {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN).build()
    private var focus: AudioFocusRequest? = null
    private var track: AudioTrack? = null

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> onFocus(FocusChange.GAIN)
            AudioManager.AUDIOFOCUS_LOSS -> onFocus(FocusChange.LOSS)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onFocus(FocusChange.LOSS_TRANSIENT)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onFocus(FocusChange.LOSS_TRANSIENT_CAN_DUCK)
        }
    }

    override fun requestFocus(): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(listener, Handler(Looper.getMainLooper()))
            .build()
        focus = request
        return audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun abandonFocus() {
        focus?.let { audioManager.abandonAudioFocusRequest(it) }
        focus = null
    }

    override fun open(format: PcmFormat, capacityFrames: Int, bufferFrames: Int): Boolean {
        close()
        val mask = if (format.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val encoding = if (format.format == SampleFormat.F32LE) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        val mode = when (settings.performance) {
            "none" -> AudioTrack.PERFORMANCE_MODE_NONE
            "power_saving" -> AudioTrack.PERFORMANCE_MODE_POWER_SAVING
            else -> AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
        }
        return try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setEncoding(encoding).setSampleRate(format.rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(capacityFrames * format.frameBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(mode)
                .build()
            if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); return false }
            t.setBufferSizeInFrames(bufferFrames) // starts small; the engine grows it on underruns
            track = t
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun play() { track?.play() }
    override fun pause() { track?.pause() }
    override fun flush() { track?.flush() }

    override fun close() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }

    override fun setVolume(volume: Float) { track?.setVolume(volume) }

    override fun write(buf: ByteArray, off: Int, len: Int): Int {
        val t = track ?: return -1
        return t.write(ByteBuffer.wrap(buf, off, len), len, AudioTrack.WRITE_BLOCKING)
    }

    override fun underruns(): Int = track?.underrunCount ?: 0
    override fun setBufferFrames(frames: Int) { track?.setBufferSizeInFrames(frames) }
}
