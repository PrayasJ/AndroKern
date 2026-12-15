package dev.androkern.installer

import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddonRunnerTest {
    private val catalogDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private val catalog = Catalog { File(catalogDir, it).readText() }

    private class Fake(val fail: Boolean = false) : CommandRunner {
        val scripts = mutableListOf<String>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            scripts += cmd.argv.last()
            return if (fail) CommandResult(100, "E: unable to locate package", false) else CommandResult(0, "", false)
        }
    }

    private class Env(val catalog: Catalog, val runner: Fake = Fake(), var free: Long = 10L shl 30, base: Boolean = true) {
        val layout = newLayout()
        val store = StateStore(File(layout.state, "state.json")).also { st -> st.update { if (base) it.with("install.base", "done") else it } }
        val events = mutableListOf<String>()
        fun addon(keep: Set<String> = emptySet()) = AddonRunner(
            layout, store, Journal(File(layout.state, "journal.log")), catalog.guiXfce, keep, File("/lib"), runner,
            object : AddonEvents { override fun stageStarted(stage: AddonStage) { events += stage.name } }, freeBytes = { free })
    }

    @Test fun installRunsOneAptTransactionWithTheAddonPackagesAndRecordsState() {
        val e = Env(catalog)
        e.addon().install()
        assertEquals(listOf("PREFLIGHT", "PACKAGES", "FINALIZE"), e.events)
        assertEquals(1, e.runner.scripts.size)
        assertTrue("apt-get install -y --no-install-recommends" in e.runner.scripts[0] && "xfce4" in e.runner.scripts[0])
        assertEquals("done", e.store.load().get("addon.gui-xfce"))
    }

    @Test fun installingTwiceDoesNothingTheSecondTime() {
        val e = Env(catalog)
        e.addon().install(); e.addon().install()
        assertEquals(1, e.runner.scripts.size)
    }

    @Test fun refusesWithoutABaseInstall() {
        val e = Env(catalog, base = false)
        assertFailsWith<AddonException> { e.addon().install() }
        assertTrue(e.runner.scripts.isEmpty())
    }

    @Test fun refusesWhenThereIsNotEnoughSpaceBeforeTouchingAnything() {
        val e = Env(catalog, free = 100L shl 20)
        assertFailsWith<InsufficientSpaceException> { e.addon().install() }
        assertTrue(e.runner.scripts.isEmpty())
        assertFalse(e.addon().isInstalled)
    }

    @Test fun aFailedInstallIsNotRecordedAsDoneAndCanBeRetried() {
        val bad = Env(catalog, Fake(fail = true))
        assertFailsWith<AddonException> { bad.addon().install() }
        assertFalse(bad.addon().isInstalled)
        val good = Env(catalog); good.addon().install()
        assertTrue(good.addon().isInstalled)
    }

    @Test fun installTakesASnapshotOfTheManualPackagesFirst() {
        val e = Env(catalog); e.addon().install()
        val script = e.runner.scripts[0]
        assertTrue(script.indexOf("apt-mark showmanual") in 0 until script.indexOf("apt-get install"))
    }

    @Test fun removeMarksAddonPackagesAutoAndAutoremovesInsteadOfPurgingByName() {
        val e = Env(catalog)
        e.addon().install()
        e.addon(keep = setOf("libexpat1", "libzstd1")).remove()
        val script = e.runner.scripts.last()
        assertTrue("apt-mark auto" in script && "autoremove --purge" in script)
        assertFalse("apt-get purge" in script, "must not purge packages by name (core libraries depend on some of them)")
        assertFalse("libexpat1" in script || "libzstd1" in script, "packages the base needs are never touched")
        assertTrue("xfce4" in script && "manual-before" in script)
        assertFalse(e.addon().isInstalled)
        assertEquals(null, e.store.load().get("component.gui-xfce"))
    }
}
