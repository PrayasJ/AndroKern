package dev.androkern.app.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

sealed interface DesktopState {
    data object Stopped : DesktopState
    data object Starting : DesktopState
    data object Running : DesktopState
    data class Failed(val message: String) : DesktopState
}

/**
 * The desktop's lifecycle: compositor first (so the Wayland socket exists), then the guest session, then watch it.
 * Plain Kotlin so the state machine is unit-tested on the host; threads are injected.
 */
class DesktopRunner(
    private val host: CompositorApi,
    private val background: (() -> Unit) -> Unit = { Thread(it, "desktop-start").apply { isDaemon = true }.start() },
    private val watcher: (() -> Unit) -> Unit = { Thread(it, "desktop-watch").apply { isDaemon = true }.start() },
) {
    private val _state = MutableStateFlow<DesktopState>(DesktopState.Stopped)
    val state: StateFlow<DesktopState> = _state

    private val lock = Any()
    private var guest: GuestDesktop? = null
    private var generation = 0

    /** Starts unless already starting or running. A Failed desktop may be started again (retry). */
    fun start(socketDir: File, guestFactory: () -> GuestDesktop) {
        val gen: Int
        synchronized(lock) {
            if (_state.value is DesktopState.Starting || _state.value is DesktopState.Running) return
            _state.value = DesktopState.Starting
            gen = ++generation
        }
        background { launch(gen, socketDir, guestFactory) }
    }

    private fun launch(gen: Int, socketDir: File, guestFactory: () -> GuestDesktop) {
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
        }
        watcher { onGuestExit(gen, runCatching { p.waitFor() }.getOrDefault(-1)) }
    }

    /** The guest session ended by itself (crash or the user logged out). Ignored if we stopped it. */
    fun onGuestExit(gen: Int, code: Int) {
        val g: GuestDesktop?
        synchronized(lock) {
            if (gen != generation || _state.value != DesktopState.Running) return
            g = guest; guest = null
            _state.value = DesktopState.Failed("The desktop session ended (exit code $code).")
        }
        g?.stop(); host.stop()
    }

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
        g?.stop(); host.stop()
    }

    /** Leave a Failed state without retrying. */
    fun dismissFailure() { synchronized(lock) { if (_state.value is DesktopState.Failed) _state.value = DesktopState.Stopped } }

    fun generation(): Int = synchronized(lock) { generation }
}
