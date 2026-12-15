package dev.androkern.app

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import dev.androkern.app.terminal.SessionRegistry
import dev.androkern.app.terminal.TerminalSessions
import dev.androkern.installer.Layout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Tabs, the foreground service and the hang-up close, against the installed rootfs (see TerminalSessionInstrumentedTest). */
class SessionRegistryInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext

    private fun waitFor(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out waiting for $what")
    }

    private fun serviceRunning(): Boolean {
        val out = inst.uiAutomation.executeShellCommand("dumpsys activity services ${ctx.packageName}").use { String(java.io.FileInputStream(it.fileDescriptor).readBytes()) }
        return "isForeground=true" in out
    }

    @Test
    fun tabsOpenCloseAndTheServiceFollowsThem() {
        val layout = listOf("e2e-bash", "e2e-zsh").map { Layout(File(ctx.filesDir, it)) }.firstOrNull { TerminalSessions.account(it) != null }
        assumeTrue("needs a finished install", layout != null)
        val account = TerminalSessions.account(layout!!)!!
        val tabs = ArrayList<dev.androkern.app.terminal.Tab>()
        inst.runOnMainSync {
            repeat(2) { tabs += SessionRegistry.open(ctx, layout, account).also { it.session.updateSize(80, 24, 10, 20) } }
        }
        assertEquals(listOf("${account.shell} ${tabs[0].id}", "${account.shell} ${tabs[1].id}"), tabs.map { it.title })
        waitFor(60_000, "both shells to be running") { tabs.all { it.session.emulator?.screen?.transcriptText?.isNotBlank() == true } }
        waitFor(10_000, "the foreground service") { serviceRunning() }

        inst.runOnMainSync { SessionRegistry.close(tabs[0], graceMs = 3000) }
        waitFor(15_000, "tab 1 to close") { !tabs[0].session.isRunning }
        waitFor(5_000, "tab 1 to be forgotten") { SessionRegistry.tabs.none { it.id == tabs[0].id } }
        assertTrue("the other tab must keep running", tabs[1].session.isRunning)

        inst.runOnMainSync { SessionRegistry.closeAll(graceMs = 3000) }
        waitFor(15_000, "all tabs to close") { SessionRegistry.tabs.isEmpty() }
        waitFor(10_000, "the service to stop") { !serviceRunning() }
    }
}
