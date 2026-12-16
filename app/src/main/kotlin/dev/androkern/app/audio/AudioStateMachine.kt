package dev.androkern.app.audio

/** What the audio focus system told us (mapped from `AudioManager.AUDIOFOCUS_*` by the platform glue). */
enum class FocusChange { GAIN, LOSS, LOSS_TRANSIENT, LOSS_TRANSIENT_CAN_DUCK }

/** Work for the thread that owns the output. Produced by [AudioStateMachine], executed in order. */
sealed interface AudioAction {
    data object RequestFocus : AudioAction
    data object AbandonFocus : AudioAction
    data object Open : AudioAction
    data object Play : AudioAction
    data object Pause : AudioAction
    data object Close : AudioAction
    data class SetVolume(val volume: Float) : AudioAction
}

enum class AudioState {
    /** No stream: no track, no focus, nothing to do. The reader sleeps until the pipe has data. */
    IDLE,
    /** Audible data arrived; waiting for the answer to the focus request. */
    WAITING_FOCUS,
    PLAYING,
    /** Focus is lost (transient or permanent) or was denied: incoming data is dropped, the track is paused or closed. */
    PAUSED,
}

/**
 * The lifecycle of one playback session, without any Android or threading: inputs are events with a timestamp, the output
 * is a list of [AudioAction]s. Silence (all-zero data, which PipeWire keeps sending for a while after a stream ends) never
 * starts playback and does not keep it alive, so the track and focus are released shortly after the sound stops.
 */
class AudioStateMachine(private val settings: AudioSettings) {
    var state = AudioState.IDLE
        private set
    private var lastAudibleMs = 0L
    private var lostAtMs = 0L
    private var permanentLoss = false
    private var ducked = false
    private var trackOpen = false
    private var holdingFocus = false

    /** True when incoming PCM must be dropped instead of queued. */
    val discarding: Boolean get() = state == AudioState.PAUSED

    /** How long the reader may sleep: forever when idle (no background work), otherwise until the next idle check. */
    fun pollTimeoutMs(): Int = if (state == AudioState.IDLE) -1 else TICK_MS

    /** A chunk of [bytes] bytes arrived; [audible] is false for all-zero data. */
    fun onData(nowMs: Long, audible: Boolean): List<AudioAction> {
        if (audible) lastAudibleMs = nowMs
        return when (state) {
            AudioState.IDLE -> if (audible) { state = AudioState.WAITING_FOCUS; listOf(AudioAction.RequestFocus) } else emptyList()
            AudioState.PAUSED ->
                // Permanent loss: ask again once the other app has had time, but only for real sound.
                if (audible && permanentLoss && nowMs - lostAtMs >= settings.focusRetryMs) {
                    state = AudioState.WAITING_FOCUS; listOf(AudioAction.RequestFocus)
                } else emptyList()
            else -> emptyList()
        }
    }

    /** The platform answered the [AudioAction.RequestFocus]. */
    fun onFocusResult(granted: Boolean, nowMs: Long): List<AudioAction> {
        if (state != AudioState.WAITING_FOCUS) return emptyList()
        if (!granted) {
            state = AudioState.PAUSED; permanentLoss = true; lostAtMs = nowMs
            return emptyList()
        }
        holdingFocus = true; permanentLoss = false
        state = AudioState.PLAYING
        val out = ArrayList<AudioAction>()
        if (!trackOpen) { out += AudioAction.Open; trackOpen = true }
        if (ducked) out += AudioAction.SetVolume(settings.duckVolume)
        out += AudioAction.Play
        return out
    }

    fun onFocusChange(change: FocusChange, nowMs: Long): List<AudioAction> {
        if (state == AudioState.IDLE) return emptyList()
        return when (change) {
            FocusChange.GAIN -> {
                val wasDucked = ducked
                ducked = false
                when (state) {
                    AudioState.PAUSED -> if (holdingFocus && !permanentLoss) {
                        state = AudioState.PLAYING; lastAudibleMs = nowMs
                        listOf(AudioAction.SetVolume(1f), AudioAction.Play)
                    } else emptyList()
                    else -> if (wasDucked) listOf(AudioAction.SetVolume(1f)) else emptyList()
                }
            }
            FocusChange.LOSS_TRANSIENT -> pauseFor(nowMs, permanent = false)
            FocusChange.LOSS -> pauseFor(nowMs, permanent = true)
            FocusChange.LOSS_TRANSIENT_CAN_DUCK -> {
                ducked = true
                if (state == AudioState.PLAYING) listOf(AudioAction.SetVolume(settings.duckVolume)) else emptyList()
            }
        }
    }

    private fun pauseFor(nowMs: Long, permanent: Boolean): List<AudioAction> {
        permanentLoss = permanent; lostAtMs = nowMs
        val was = state
        state = AudioState.PAUSED
        val out = ArrayList<AudioAction>()
        if (was == AudioState.PLAYING) out += AudioAction.Pause
        if (permanent && holdingFocus) { holdingFocus = false; out += AudioAction.AbandonFocus }
        return out
    }

    /** Periodic check while not idle: releases everything after [AudioSettings.idleMs] without audible data. */
    fun onTick(nowMs: Long): List<AudioAction> {
        if (state == AudioState.IDLE || nowMs - lastAudibleMs < settings.idleMs) return emptyList()
        return shutDown()
    }

    /** Ends the session whatever the state (the bridge stops, or the app is going away). */
    fun onStop(): List<AudioAction> = if (state == AudioState.IDLE) emptyList() else shutDown()

    private fun shutDown(): List<AudioAction> {
        val out = ArrayList<AudioAction>()
        if (trackOpen) out += AudioAction.Close
        if (holdingFocus || state == AudioState.WAITING_FOCUS) out += AudioAction.AbandonFocus
        state = AudioState.IDLE
        trackOpen = false; holdingFocus = false; permanentLoss = false; ducked = false
        return out
    }

    companion object { const val TICK_MS = 250 }
}
