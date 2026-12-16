package dev.androkern.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import dev.androkern.installer.safety.RestartPolicy
import java.io.File

sealed interface DesktopState {
    data object Stopped : DesktopState
    data object Starting : DesktopState
    data object Running : DesktopState
    /** [crashed]: the session died by itself and automatic restarts are used up, so the UI offers "restart" instead of "try again". */
    data class Failed(val message: String, val crashed: Boolean = false) : DesktopState
}

/**
 * The desktop's lifecycle: compositor first (so the Wayland socket exists), then the guest session, then watch it.
 * Plain Kotlin so the state machine is unit-tested on the host; threads are injected.
 */
class DesktopRunner(
    private val host: CompositorApi,
    private val background: (() -> Unit) -> Unit = { Thread(it, "desktop-start").apply { isDaemon = true }.start() },
    private val watcher: (() -> Unit) -> Unit = { Thread(it, "desktop-watch").apply { isDaemon = true }.start() },
    /** Runs on the start thread BEFORE the compositor creates its socket: stale sockets and orphan guest processes. */
    private val beforeStart: () -> Unit = {},
    /** Runs on a background thread after a stop or a crash: kills whatever of the guest is still alive. */
    private val afterStop: () -> Unit = {},
    /** Restart policy for sessions that die by themselves with a failure exit code; null = never restart. */
    private val policy: RestartPolicy? = null,
    private val delayed: (Long, () -> Unit) -> Unit = { ms, f -> Thread({ Thread.sleep(ms); f() }, "desktop-restart").apply { isDaemon = true }.start() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<DesktopState>(DesktopState.Stopped)
    val state: StateFlow<DesktopState> = _state

    private val lock = Any()
    private var guest: GuestDesktop? = null
    private var generation = 0
    private var lastSocketDir: File? = null
    private var lastFactory: (() -> GuestDesktop)? = null

    /** Starts unless already starting or running. A Failed desktop may be started again (retry). */
    fun start(socketDir: File, guestFactory: () -> GuestDesktop) {
        val gen: Int
        synchronized(lock) {
            if (_state.value is DesktopState.Starting || _state.value is DesktopState.Running) return
            _state.value = DesktopState.Starting
            gen = ++generation
            lastSocketDir = socketDir; lastFactory = guestFactory
            policy?.reset() // started by the user (or the retry button): a fresh count
        }
        background { launch(gen, socketDir, guestFactory) }
    }

    private fun launch(gen: Int, socketDir: File, guestFactory: () -> GuestDesktop) {
        runCatching(beforeStart)
        if (!host.start(socketDir)) return fail(gen, "The desktop display could not be started. This build may not include the compositor.")
        val g: GuestDesktop
        val p: Process
        try { g = guestFactory(); p = g.start() } catch (e: Throwable) {
            host.stop()
            return fail(gen, e.message ?: "The desktop session could not be started.")
        }
        synchronized(lock) {
            if (gen != generation) { g.stop(); host.stop(); return } // stopped while starting
            guest = g
            _state.value = DesktopState.Running
            policy?.onStarted(clock())
        }
        watcher { onGuestExit(gen, runCatching { p.waitFor() }.getOrDefault(-1)) }
    }

    /**
     * The guest session ended by itself (crash or the user logged out). Ignored if we stopped it. A failure exit code goes
     * through the restart [policy] (backoff, then give up with a visible "stopped, restart?" state); exit code 0 is a logout.
     */
    fun onGuestExit(gen: Int, code: Int) {
        val g: GuestDesktop?
        var restart: Pair<Int, Long>? = null
        synchronized(lock) {
            if (gen != generation || _state.value != DesktopState.Running) return
            g = guest; guest = null
            val d = if (code != 0) policy?.onUnexpectedExit(clock()) else null
            when (d) {
                is RestartPolicy.Decision.Restart -> { _state.value = DesktopState.Starting; restart = ++generation to d.delayMs }
                is RestartPolicy.Decision.GiveUp -> _state.value = DesktopState.Failed("The desktop stopped unexpectedly ${d.crashes} times in a row (last exit code $code). Restart it?", crashed = true)
                null -> _state.value = DesktopState.Failed("The desktop session ended (exit code $code).")
            }
        }
        cleanup(g)
        restart?.let { (newGen, ms) ->
            val dir = lastSocketDir; val factory = lastFactory
            if (dir != null && factory != null) delayed(ms) { if (synchronized(lock) { newGen == generation }) launch(newGen, dir, factory) }
        }
    }

    private fun cleanup(g: GuestDesktop?) { g?.stop(); host.stop(); background { runCatching(afterStop) } }

    private fun fail(gen: Int, message: String) {
        synchronized(lock) { if (gen == generation) _state.value = DesktopState.Failed(message) }
    }

    /** Stops everything. Safe in any state; also cancels a start in progress. */
    fun stop() {
        val g: GuestDesktop?
        synchronized(lock) {
            generation++ // invalidates a start in progress and the watcher
            g = guest; guest = null
            _state.value = DesktopState.Stopped
        }
        cleanup(g)
    }

    /** Leave a Failed state without retrying. */
    fun dismissFailure() { synchronized(lock) { if (_state.value is DesktopState.Failed) _state.value = DesktopState.Stopped } }

    fun generation(): Int = synchronized(lock) { generation }
}
