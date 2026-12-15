package dev.androkern.installer

/**
 * Crash-loop detection and safe mode. Every start counts as an unclean attempt until [markHealthy] is called
 * (after the app has stayed up and its health check passed). [threshold] consecutive unclean attempts enable
 * safe mode, in which the app starts only the recovery UI (doctor, backup/export, reset options), never the
 * guest or the compositor.
 */
class BootGuard(private val store: StateStore, private val threshold: Int = 3) {
    data class Boot(val attempts: Int, val safeMode: Boolean)

    fun begin(): Boot {
        val s = store.update { st ->
            val n = st.int(ATTEMPTS) + 1
            st.with(ATTEMPTS, n.toString()).let { if (n >= threshold) it.with(SAFE, "true") else it }
        }
        return Boot(s.int(ATTEMPTS), s.bool(SAFE))
    }

    fun markHealthy() {
        store.update { it.with(ATTEMPTS, "0") }
    }

    fun leaveSafeMode() {
        store.update { it.with(ATTEMPTS, "0").with(SAFE, null) }
    }

    fun isSafeMode(): Boolean = store.load().bool(SAFE)

    companion object {
        const val ATTEMPTS = "boot.attempts"
        const val SAFE = "boot.safeMode"
    }
}
