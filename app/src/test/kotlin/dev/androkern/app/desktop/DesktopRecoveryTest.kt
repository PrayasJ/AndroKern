package dev.androkern.app.desktop

import dev.androkern.installer.safety.RestartPolicy
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Crash recovery in the desktop runner: restart with backoff, give up visibly, hooks around start and stop. */
class DesktopRecoveryTest {
    private class FakeHost : CompositorApi {
        var started = 0; var stopped = 0
        override fun start(socketDir: File): Boolean { started++; return true }
        override fun stop() { stopped++ }
        override fun stats() = ""
    }
    private class FakeProcess : Process() {
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = InputStream.nullInputStream()
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() {}
    }
    private class FakeGuest : GuestDesktop { var stops = 0; override fun start(): Process = FakeProcess(); override fun stop() { stops++ } }

    private val dir = File("/tmp/x")
    private val events = ArrayList<String>()
    private val delays = ArrayList<Long>()
    private var now = 0L

    private fun runner(host: FakeHost, policy: RestartPolicy? = RestartPolicy(), pendingDelays: MutableList<() -> Unit>? = null) = DesktopRunner(
        host, background = { it() }, watcher = {},
        beforeStart = { events += "before" }, afterStop = { events += "after" }, policy = policy,
        delayed = { ms, f -> delays += ms; if (pendingDelays != null) pendingDelays += f else f() }, clock = { now },
    )

    @Test fun recoveryRunsBeforeTheCompositorStartsAndAfterEveryStop() {
        val host = FakeHost(); val r = runner(host); r.start(dir) { FakeGuest() }
        assertEquals(listOf("before"), events)
        r.stop()
        assertEquals(listOf("before", "after"), events)
    }

    @Test fun aCrashRestartsTheDesktopWithBackoff() {
        val host = FakeHost(); val r = runner(host); val guests = ArrayList<FakeGuest>()
        r.start(dir) { FakeGuest().also { guests += it } }
        now = 5_000; r.onGuestExit(r.generation(), 139)
        assertEquals(DesktopState.Running, r.state.value, "restarted")
        assertEquals(2, host.started); assertEquals(listOf(1_000L), delays)
        assertEquals(1, guests[0].stops, "the dead session was cleaned up")
        now = 8_000; r.onGuestExit(r.generation(), 139)
        assertEquals(listOf(1_000L, 2_000L), delays)
        assertEquals(3, host.started)
    }

    @Test fun tooManyCrashesGiveUpWithAVisibleRestartOffer() {
        val host = FakeHost(); val r = runner(host)
        r.start(dir) { FakeGuest() }
        for (i in 1..4) { now += 3_000; r.onGuestExit(r.generation(), 137) }
        val s = assertIs<DesktopState.Failed>(r.state.value)
        assertTrue(s.crashed && "Restart it?" in s.message, s.message)
        // the user presses restart: a clean slate, and it runs again
        r.start(dir) { FakeGuest() }
        assertEquals(DesktopState.Running, r.state.value)
    }

    @Test fun aLogoutIsNotACrashAndIsNeverRestarted() {
        val host = FakeHost(); val r = runner(host); r.start(dir) { FakeGuest() }
        r.onGuestExit(r.generation(), 0)
        assertEquals(DesktopState.Failed("The desktop session ended (exit code 0)."), r.state.value)
        assertEquals(1, host.started)
    }

    @Test fun stoppingDuringTheBackoffCancelsTheRestart() {
        val host = FakeHost(); val pending = ArrayList<() -> Unit>(); val r = runner(host, pendingDelays = pending)
        r.start(dir) { FakeGuest() }
        r.onGuestExit(r.generation(), 139)
        assertEquals(DesktopState.Starting, r.state.value, "waiting out the backoff")
        r.stop()
        pending.forEach { it() }
        assertEquals(DesktopState.Stopped, r.state.value); assertEquals(1, host.started, "the late restart did nothing")
    }

    @Test fun withoutAPolicyBehaviourIsUnchanged() {
        val r = runner(FakeHost(), policy = null); r.start(dir) { FakeGuest() }
        r.onGuestExit(r.generation(), 139)
        assertEquals(DesktopState.Failed("The desktop session ended (exit code 139)."), r.state.value)
    }
}
