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
        fun addon(keep: Set<String> = emptySet(), cat: Catalog = catalog) = AddonRunner(
            layout, store, Journal(File(layout.state, "journal.log")), cat.guiXfce, keep, File("/lib"), runner,
            object : AddonEvents { override fun stageStarted(stage: AddonStage) { events += stage.name } }, freeBytes = { free }, apps = cat.apps)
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

    @Test fun installWritesTheSessionScriptsIntoTheRootfsAndRecordsTheVersion() {
        val e = Env(catalog); e.addon().install()
        val session = File(e.layout.rootfs, "opt/androkern/bin/androkern-session")
        assertTrue(session.isFile && session.canExecute(), "session script is executable")
        assertTrue(session.readText().startsWith("#!/bin/bash"))
        val env = File(e.layout.rootfs, "opt/androkern/bin/androkern-gpu-env")
        assertTrue(env.isFile && !env.canExecute(), "the env file is sourced, not executed")
        assertEquals(catalog.guiXfce.version.toString(), e.store.load().get("component.gui-xfce"))
        assertTrue("labwc" in e.runner.scripts[0] && "xwayland" in e.runner.scripts[0])
    }

    @Test fun removeDeletesTheScriptsAndTheirEmptyDirectoriesButNotOtherOptContent() {
        val e = Env(catalog); e.addon().install()
        File(e.layout.rootfs, "opt/androkern-gpu").mkdirs()
        e.addon().remove()
        assertFalse(File(e.layout.rootfs, "opt/androkern").exists())
        assertTrue(File(e.layout.rootfs, "opt/androkern-gpu").isDirectory, "the GPU stack is not part of this add-on")
    }

    @Test fun removeKeepsFilesTheUserPutNextToTheScripts() {
        val e = Env(catalog); e.addon().install()
        File(e.layout.rootfs, "opt/androkern/bin/mine.sh").writeText("keep")
        e.addon().remove()
        assertFalse(File(e.layout.rootfs, "opt/androkern/bin/androkern-session").exists())
        assertEquals("keep", File(e.layout.rootfs, "opt/androkern/bin/mine.sh").readText())
    }

    @Test fun syncFilesRefreshesScriptsAfterAnAppUpdateAndIsANoOpWhenCurrent() {
        val e = Env(catalog); e.addon().install()
        assertFalse(e.addon().syncFiles())
        File(e.layout.rootfs, "opt/androkern/bin/androkern-session").writeText("old")
        e.store.update { it.with("component.gui-xfce", "1") }
        assertTrue(e.addon().syncFiles())
        assertTrue(File(e.layout.rootfs, "opt/androkern/bin/androkern-session").readText().startsWith("#!/bin/bash"))
        assertEquals(catalog.guiXfce.version.toString(), e.store.load().get("component.gui-xfce"))
    }

    @Test fun addonFileEntriesAreValidated() {
        val base = "id=x\nname=X\nrequires=debian\npackage=a\ndisk.mb=1\nram.mb=1\n"
        fun parse(file: String) = dev.androkern.installer.catalog.Addon.parse(dev.androkern.installer.catalog.ConfFile.parse(base + file), { "x" })
        parse("file=a|/opt/androkern/bin/a|755")
        for (bad in listOf("file=a|/etc/passwd|755", "file=a|/opt/androkern/../x|755", "file=../a|/opt/androkern/a|755", "file=a|/opt/androkern/a|777", "file=a|/opt/androkern/a")) {
            assertFailsWith<dev.androkern.installer.catalog.CatalogException>(bad) { parse(bad) }
        }
    }

    /** The shipped catalog with one more package in the desktop add-on (a newer app version). */
    private fun catalogWith(vararg extra: String) = Catalog { path ->
        val text = File(catalogDir, path).readText()
        if (path == "addons/gui-xfce.conf") text + extra.joinToString("") { "\npackage=$it" } else text
    }

    private fun installLine(script: String) = script.lines().first { "apt-get install" in it }

    @Test fun anUnchangedCatalogNeedsNoRepair() {
        val e = Env(catalog); e.addon().install()
        assertFalse(e.addon().needsRepair())
        assertFalse(e.addon().repairIsUnverified())
        assertTrue(e.addon().missingPackages().isEmpty())
    }

    @Test fun aNewerCatalogWithANewPackageInstallsOnlyThatPackageAndRecordsIt() {
        val e = Env(catalog); e.addon().install()
        val newer = catalogWith("htop")
        val a = e.addon(cat = newer)
        assertTrue(a.needsRepair())
        assertEquals(listOf("htop"), a.missingPackages())
        a.repair()
        val line = installLine(e.runner.scripts.last())
        assertTrue(line.endsWith("htop"), line)
        assertFalse("xfce4" in line, line)
        assertFalse(e.addon(cat = newer).needsRepair())
        assertTrue("htop" in e.store.load().get("component.gui-xfce.packages")!!)
    }

    @Test fun repairRunsTheSameStagesAsInstallAndChecksSpaceFirst() {
        val e = Env(catalog); e.addon().install()
        e.events.clear()
        e.addon(cat = catalogWith("htop")).repair()
        assertEquals(listOf("PREFLIGHT", "PACKAGES", "FINALIZE"), e.events)
        val low = Env(catalog, free = 150L shl 20); low.addon().also { low.store.update { s -> s.with("addon.gui-xfce", "done").with("component.gui-xfce.packages", "x") } }
        val before = low.runner.scripts.size
        assertFailsWith<InsufficientSpaceException> { low.addon(cat = catalogWith("htop")).repair() }
        assertEquals(before, low.runner.scripts.size)
    }

    @Test fun aFailedRepairChangesNothingAndTheNextRunContinues() {
        val e = Env(catalog); e.addon().install()
        val newer = catalogWith("htop", "ncdu")
        val failing = Env(catalog, Fake(fail = true))
        failing.store.update { s -> s.with("install.base", "done").with("addon.gui-xfce", "done").with("component.gui-xfce.packages", e.store.load().get("component.gui-xfce.packages")!!) }
        assertFailsWith<AddonException> { failing.addon(cat = newer).repair() }
        assertTrue(failing.addon(cat = newer).needsRepair())
        // the retry (a working runner on the same state) installs exactly the two missing packages
        val ok = Env(catalog)
        ok.store.update { s -> s.with("install.base", "done").with("addon.gui-xfce", "done").with("component.gui-xfce.packages", e.store.load().get("component.gui-xfce.packages")!!) }
        ok.addon(cat = newer).repair()
        val line = installLine(ok.runner.scripts.last())
        assertTrue("htop" in line && "ncdu" in line && "xfce4" !in line, line)
        assertFalse(ok.addon(cat = newer).needsRepair())
    }

    @Test fun anInstallFromBeforeTheListWasRecordedIsRepairedOnceThenSettled() {
        val e = Env(catalog)
        e.store.update { s -> s.with("addon.gui-xfce", "done") } // legacy: no packages record
        val a = e.addon()
        assertTrue(a.needsRepair()); assertTrue(a.repairIsUnverified())
        a.repair()
        assertFalse(e.addon().needsRepair()); assertFalse(e.addon().repairIsUnverified())
    }

    @Test fun removalAfterARepairAlsoHandsTheNewPackagesBackAndClearsTheRecord() {
        val e = Env(catalog); e.addon().install()
        val newer = catalogWith("htop")
        e.addon(cat = newer).repair()
        e.addon(keep = setOf("libzstd1"), cat = newer).remove()
        val script = e.runner.scripts.last()
        assertTrue("apt-mark auto" in script && "htop" in script && "autoremove --purge" in script)
        assertFalse(e.addon(cat = newer).isInstalled)
        assertEquals(null, e.store.load().get("component.gui-xfce.packages"))
        assertFalse(e.addon(cat = newer).needsRepair())
    }
}
