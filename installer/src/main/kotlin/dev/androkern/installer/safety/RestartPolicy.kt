package dev.androkern.installer.safety

/**
 * When a desktop session (compositor + guest) dies by itself, decide whether to restart it automatically. Unexpected exits
 * are counted in a sliding window; each restart waits longer (exponential backoff, capped); too many in the window gives up
 * and the UI shows a visible "the desktop stopped, restart?" state instead of looping forever. A session that stayed up for
 * [stableMs] resets the count. A user-requested stop is not a crash and never goes through here.
 */
class RestartPolicy(
    private val maxCrashes: Int = 3,
    private val windowMs: Long = 120_000,
    private val baseDelayMs: Long = 1_000,
    private val maxDelayMs: Long = 15_000,
    private val stableMs: Long = 60_000,
) {
    sealed interface Decision {
        data class Restart(val delayMs: Long, val attempt: Int) : Decision
        data class GiveUp(val crashes: Int) : Decision
    }

    private val crashes = ArrayList<Long>()

    @Synchronized fun onStarted(nowMs: Long) { startedAt = nowMs }
    private var startedAt = -1L

    /** The session ended unexpectedly at [nowMs]. */
    @Synchronized fun onUnexpectedExit(nowMs: Long): Decision {
        if (startedAt >= 0 && nowMs - startedAt >= stableMs) crashes.clear() // it ran fine for a while: not a crash loop
        crashes.removeAll { nowMs - it > windowMs }
        crashes += nowMs
        if (crashes.size > maxCrashes) return Decision.GiveUp(crashes.size)
        val delay = minOf(maxDelayMs, baseDelayMs shl (crashes.size - 1))
        return Decision.Restart(delay, crashes.size)
    }

    /** The user pressed "restart" or started it by hand: begin with a clean slate. */
    @Synchronized fun reset() { crashes.clear(); startedAt = -1L }

    @Synchronized fun crashCount(): Int = crashes.size
}
