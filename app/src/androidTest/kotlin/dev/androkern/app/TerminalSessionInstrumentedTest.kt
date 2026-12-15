package dev.androkern.app

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.terminal.TerminalSession
import dev.androkern.app.terminal.AkSessionClient
import dev.androkern.app.terminal.TerminalSessions
import dev.androkern.installer.Layout
import dev.androkern.installer.exec.Command
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The terminal engine on a real device: a PTY is created through libtermux.so, bytes flow both ways through the
 * emulator, the window size reaches the child (TIOCSWINSZ) and a proot login shell in the installed rootfs works.
 * The proot test needs a finished install: run InstallEndToEndTest first (e2e=true) and keep the app installed.
 */
class TerminalSessionInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext

    private fun onMain(f: () -> Unit) = inst.runOnMainSync(f)

    private fun start(cmd: Command, cols: Int = 80, rows: Int = 24): TerminalSession {
        lateinit var s: TerminalSession
        onMain {
            s = TerminalSessions.start(cmd, AkSessionClient(ctx))
            s.updateSize(cols, rows, 10, 20) // what TerminalView does once it has a size: starts the emulator and the child
        }
        return s
    }

    private fun text(s: TerminalSession): String =
        s.emulator?.screen?.transcriptText.orEmpty()

    private fun waitFor(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out waiting for $what")
    }

    private fun sh(script: String) = Command(listOf("/system/bin/sh", "-c", script), mapOf("PATH" to "/system/bin", "TERM" to "xterm-256color"))

    @Test
    fun outputAndExitStatusReachTheEmulator() {
        val s = start(sh("echo hello-pty; stty size; exit 7"))
        waitFor(10_000, "the child to exit") { !s.isRunning }
        val t = text(s)
        assertTrue("output missing: $t", t.contains("hello-pty"))
        assertTrue("initial size should be 24 rows by 80 columns: $t", t.contains("24 80"))
        assertEquals(7, s.exitStatus)
    }

    @Test
    fun resizeReachesTheChildProcess() {
        val s = start(sh("sleep 2; stty size"))
        Thread.sleep(500)
        onMain { s.updateSize(100, 30, 10, 20) }
        waitFor(10_000, "the child to exit") { !s.isRunning }
        assertTrue("child should see 30 rows by 100 columns: ${text(s)}", text(s).contains("30 100"))
    }

    @Test
    fun keyboardInputReachesTheChild() {
        val s = start(sh("read -r line; echo got:\$line; exit 0"))
        Thread.sleep(300)
        onMain { s.write("typed-text\r") }
        waitFor(10_000, "the child to exit") { !s.isRunning }
        assertTrue(text(s), text(s).contains("got:typed-text"))
    }

    @Test
    fun loginShellInTheInstalledRootfsWorks() {
        val layout = listOf("e2e-bash", "e2e-zsh").map { Layout(File(ctx.filesDir, it)) }
            .firstOrNull { TerminalSessions.account(it) != null }
        assumeTrue("needs a finished install (run InstallEndToEndTest, keep the app installed)", layout != null)
        val account = TerminalSessions.account(layout!!)!!
        assertNotNull(account)
        val s = start(TerminalSessions.loginCommand(ctx, layout, account.user), 100, 30)
        waitFor(60_000, "a shell prompt") { text(s).trimEnd().let { it.endsWith("$") || it.endsWith("%") || it.endsWith("#") } }
        onMain { s.write("echo MARK-\$(id -un)-\$(id -u)-\$SHELL; exit\r") }
        waitFor(60_000, "the shell to exit") { !s.isRunning }
        val t = text(s)
        assertTrue("login shell did not run as ${account.user}: $t", Regex("(?m)^MARK-${account.user}-1000-/(usr/)?bin/(bash|zsh)\\s*$").containsMatchIn(t))
        assertEquals(0, s.exitStatus)
    }
}
