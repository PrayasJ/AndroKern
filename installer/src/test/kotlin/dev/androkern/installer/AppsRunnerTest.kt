package dev.androkern.installer

import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.net.Downloader
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The optional apps (browsers, code editors) of the desktop add-on: choice, install, later add and remove, repair, tarball apps. */
class AppsRunnerTest {
    private val catalogDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private fun catalog(edit: (String, String) -> String = { _, t -> t }) = Catalog { p -> edit(p, File(catalogDir, p).readText()) }

    /** Records guest scripts; an unpack command creates the file the app definition expects, unless [brokenUnpack]. */
    private class Fake(val brokenUnpack: Boolean = false, val fail: Boolean = false) : CommandRunner {
        val scripts = mutableListOf<String>()
        val unpacks = mutableListOf<List<String>>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            if ("-xzf" in cmd.argv) {
                unpacks += cmd.argv
                if (!brokenUnpack) File(File(cmd.argv[cmd.argv.indexOf("-C") + 1]), "zed.app/bin/zed").also { it.parentFile.mkdirs(); it.writeText("zed ${unpacks.size}") }
                return CommandResult(0, "", false)
            }
            scripts += cmd.argv.last()
            return if (fail) CommandResult(100, "E: boom", false) else CommandResult(0, "", false)
        }
    }

    private class FakeDownloader : Downloader() {
        val calls = mutableListOf<List<Any?>>()
        override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
            calls += listOf(url, dest.name, sha256, size); dest.parentFile!!.mkdirs(); dest.writeText("tarball")
        }
    }

    private class Env(val cat: Catalog, val runner: Fake = Fake(), var free: Long = 20L shl 30) {
        val layout = newLayout()
        val store = StateStore(File(layout.state, "state.json")).also { st -> st.update { it.with("install.base", "done") } }
        val downloader = FakeDownloader()
        val events = mutableListOf<String>()
        fun addon(keep: Set<String> = setOf("git", "curl"), c: Catalog = cat) = AddonRunner(
            layout, store, Journal(File(layout.state, "journal.log")), c.guiXfce, keep, File("/lib"), runner,
            object : AddonEvents { override fun stageStarted(stage: AddonStage) { events += stage.name } },
            freeBytes = { free }, apps = c.apps, downloader = downloader)
        fun file(p: String) = File(layout.rootfs, p)
        val state get() = store.load()
    }

    private fun aptLine(script: String) = script.lines().first { it.startsWith("apt-get install") }

    // --- the choice at setup ------------------------------------------------------------------------------------------------

    @Test fun defaultInstallIsFirefoxOnlyAndWritesNoRepositories() {
        val e = Env(catalog()); e.addon().install()
        val line = aptLine(e.runner.scripts.single())
        assertTrue("firefox-esr" in line && "google-chrome" !in line && " code" !in line && "cursor" !in line, line)
        assertEquals("firefox", e.state.get("addon.gui-xfce.apps"))
        assertFalse(e.file("etc/apt/sources.list.d").exists())
        assertEquals(setOf("firefox"), e.addon().selectedApps())
    }

    @Test fun chromeAndVsCodeInstallFromTheirSignedRepositoriesWithTheVendorRepoHooksSwitchedOff() {
        val e = Env(catalog()); e.addon().install(setOf("chrome", "vscode"))
        val script = e.runner.scripts.single()
        val line = aptLine(script)
        assertTrue("google-chrome-stable" in line && " code" in line && "firefox-esr" !in line, line)
        // debconf answers go in before apt runs, and apt-get update runs after the sources exist (they are written before the script)
        assertTrue(script.indexOf("debconf-set-selections") in 0 until script.indexOf("apt-get update"))
        assertTrue("code code/add-microsoft-repo boolean false" in script)
        val src = e.file("etc/apt/sources.list.d/androkern-vscode.sources").readText()
        assertTrue("URIs: https://packages.microsoft.com/repos/code" in src && "Signed-By: /opt/androkern/share/keys/vscode.asc" in src)
        assertEquals(e.cat.app("vscode")!!.repo!!.keyContent, e.file("opt/androkern/share/keys/vscode.asc").readText())
        assertEquals("repo_add_once=\"false\"\n", e.file("etc/default/google-chrome").readText())
        assertEquals("chrome,vscode", e.state.get("addon.gui-xfce.apps"))
        assertTrue("google-chrome-stable" in e.state.get("component.gui-xfce.packages")!! && "firefox-esr" !in e.state.get("component.gui-xfce.packages")!!)
    }

    @Test fun noAppsAtAllIsAValidChoiceAndRepairNeverBringsFirefoxBack() {
        val e = Env(catalog()); e.addon().install(emptySet())
        assertTrue("firefox-esr" !in aptLine(e.runner.scripts.single()))
        assertEquals("", e.state.get("addon.gui-xfce.apps"), "an empty value means none, absent would mean the legacy default")
        assertEquals(emptySet(), e.addon().selectedApps())
        assertFalse(e.addon().needsRepair())
        // even with the package record lost (an "unverified" repair installs everything the catalog lists for the choice)
        e.store.update { it.with("component.gui-xfce.packages", null) }
        e.addon().repair()
        assertTrue("firefox-esr" !in aptLine(e.runner.scripts.last()) && "google-chrome-stable" !in e.runner.scripts.last())
    }

    @Test fun anInstallThatNeverChoseStandsForFirefoxAndRepairKeepsItThatWay() {
        val e = Env(catalog())
        e.store.update { it.with("addon.gui-xfce", "done") }   // as every build before the choice left it: no apps key, no record
        assertEquals(setOf("firefox"), e.addon().selectedApps())
        e.addon().repair()
        val line = aptLine(e.runner.scripts.single())
        assertTrue("firefox-esr" in line && "google-chrome" !in line && "zed" !in line, line)
        assertEquals(null, e.state.get("addon.gui-xfce.apps"), "repair does not turn the legacy default into a recorded choice")
    }

    @Test fun anUnknownAppIsRefusedBeforeAnythingHappens() {
        val e = Env(catalog())
        assertFailsWith<AddonException> { e.addon().install(setOf("emacs")) }
        assertTrue(e.runner.scripts.isEmpty() && !e.addon().isInstalled)
    }

    @Test fun theSpaceCheckCountsTheChosenApps() {
        val e = Env(catalog(), free = 1100L shl 20)   // enough for the desktop (600) + Firefox (250) + 200, not for 1400 more
        e.addon().install(setOf("firefox"))
        val low = Env(catalog(), free = 1100L shl 20)
        assertFailsWith<InsufficientSpaceException> { low.addon().install(setOf("vscode", "cursor")) }
        assertTrue(low.runner.scripts.isEmpty())
    }

    // --- changing the choice later ------------------------------------------------------------------------------------------

    @Test fun addingAnAppInstallsOnlyThatApp() {
        val e = Env(catalog()); e.addon().install(setOf("firefox"))
        e.addon().setApps(setOf("firefox", "cursor"))
        val script = e.runner.scripts.last()
        val line = aptLine(script)
        assertTrue(line.endsWith("cursor"), line)
        assertTrue("cursor cursor/add-cursor-repo boolean false" in script)
        assertTrue(e.file("etc/apt/sources.list.d/androkern-cursor.sources").isFile)
        assertEquals("cursor,firefox", e.state.get("addon.gui-xfce.apps"))
        assertTrue("cursor" in e.state.get("component.gui-xfce.packages")!!.split(",") && "firefox-esr" in e.state.get("component.gui-xfce.packages")!!.split(","))
        assertFalse(e.addon().needsRepair())
    }

    @Test fun removingAnAppReleasesItsPackagesAndRepositoryButNotTheCoreOrTheOthers() {
        val e = Env(catalog()); e.addon().install(setOf("firefox", "chrome"))
        e.addon().setApps(setOf("firefox"))
        val script = e.runner.scripts.last()
        assertTrue("apt-mark auto" in script && "autoremove --purge" in script && "manual-before" in script)
        assertTrue("google-chrome-stable" in script.lines().first { it.startsWith("for p in") })
        assertFalse("firefox-esr" in script, "the app that stays is not released")
        assertFalse("xfce4" in script || "labwc" in script, "core packages are never released by an app removal")
        assertFalse("apt-get purge" in script)
        assertFalse(e.file("etc/apt/sources.list.d/androkern-google-chrome.sources").exists())
        assertFalse(e.file("opt/androkern/share/keys/google-chrome.asc").exists())
        assertFalse(e.file("etc/default/google-chrome").exists())
        assertEquals("firefox", e.state.get("addon.gui-xfce.apps"))
        assertTrue("google-chrome-stable" !in e.state.get("component.gui-xfce.packages")!!)
        assertTrue(e.file("opt/androkern/bin/androkern-session").isFile, "the add-on itself stays")
    }

    @Test fun removingEveryAppLeavesAnExplicitEmptyChoice() {
        val e = Env(catalog()); e.addon().install(setOf("firefox"))
        e.addon().setApps(emptySet())
        assertEquals("", e.state.get("addon.gui-xfce.apps"))
        assertEquals(emptySet(), e.addon().selectedApps())
        assertFalse(e.addon().needsRepair())
    }

    @Test fun packagesTheBaseOrTheShellNeedStayEvenIfAnAppListedThem() {
        val e = Env(catalog()); e.addon().install(setOf("zed"))
        e.addon(keep = setOf("libfontconfig1")).setApps(emptySet())
        val script = e.runner.scripts.last()
        assertTrue("libasound2t64" in script && "libfontconfig1" !in script)
    }

    @Test fun aNoOpChangeDoesNothing() {
        val e = Env(catalog()); e.addon().install(setOf("firefox"))
        val n = e.runner.scripts.size
        e.addon().setApps(setOf("firefox"))
        assertEquals(n, e.runner.scripts.size)
    }

    @Test fun setAppsNeedsAnInstalledDesktopAndRefusesALowDisk() {
        val e = Env(catalog())
        assertFailsWith<AddonException> { e.addon().setApps(setOf("firefox")) }
        e.addon().install(emptySet())
        e.free = 300L shl 20
        val before = e.runner.scripts.size
        assertFailsWith<InsufficientSpaceException> { e.addon().setApps(setOf("vscode")) }
        assertEquals(before, e.runner.scripts.size)
        assertEquals(emptySet(), e.addon().selectedApps())
    }

    @Test fun aFailedAppInstallKeepsTheOldChoiceAndTheRetryContinues() {
        val e = Env(catalog()); e.addon().install(emptySet())
        val bad = Env(catalog(), Fake(fail = true))
        bad.store.update { s -> s.with("install.base", "done").with("addon.gui-xfce", "done").with("addon.gui-xfce.apps", "").with("component.gui-xfce.packages", e.state.get("component.gui-xfce.packages")!!) }
        assertFailsWith<AddonException> { bad.addon().setApps(setOf("chrome")) }
        assertEquals(emptySet(), bad.addon().selectedApps())
        assertTrue(Journal(File(bad.layout.state, "journal.log")).incomplete().isEmpty(), "the failure is a closed (aborted) operation")
        val ok = Env(catalog())
        ok.store.update { s -> bad.state.values.entries.fold(s) { acc, kv -> acc.with(kv.key, kv.value) } }
        ok.addon().setApps(setOf("chrome"))
        assertEquals(setOf("chrome"), ok.addon().selectedApps())
    }

    // --- whole add-on removal and file sync -----------------------------------------------------------------------------------

    @Test fun removingTheDesktopAlsoRemovesTheAppsItInstalled() {
        val e = Env(catalog()); e.addon().install(setOf("vscode", "zed"))
        e.addon().remove()
        val script = e.runner.scripts.last()
        assertTrue("code" in script.lines().first { it.startsWith("for p in") }.split(" ") && "libasound2t64" in script)
        assertFalse(e.file("etc/apt/sources.list.d/androkern-vscode.sources").exists())
        assertFalse(e.file("opt/androkern-apps").exists())
        assertFalse(e.file("opt/androkern").exists())
        assertEquals(null, e.state.get("addon.gui-xfce.apps"))
        assertEquals(null, e.state.get("component.app.zed"))
    }

    @Test fun syncFilesRestoresARepositoryEntryThatWasDeletedOrChanged() {
        val e = Env(catalog()); e.addon().install(setOf("vscode"))
        assertFalse(e.addon().syncFiles())
        val sources = e.file("etc/apt/sources.list.d/androkern-vscode.sources")
        sources.writeText("tampered")
        assertTrue(e.addon().syncFiles())
        assertTrue("Signed-By: /opt/androkern/share/keys/vscode.asc" in sources.readText())
    }

    // --- tarball app (Zed) ---------------------------------------------------------------------------------------------------

    @Test fun zedIsDownloadedWithItsPinnedChecksumUnpackedAndSwappedIn() {
        val e = Env(catalog()); e.addon().install(setOf("zed"))
        val zed = e.cat.app("zed")!!.tarball!!
        val call = e.downloader.calls.single()
        assertEquals(listOf(zed.url, "app-zed-${zed.version}.tar.gz", zed.sha256, zed.size), call)
        assertEquals("zed 1", e.file("opt/androkern-apps/zed/zed.app/bin/zed").readText())
        assertFalse(e.file("opt/androkern-apps/.zed.staging").exists())
        assertFalse(File(e.layout.downloads, "app-zed-${zed.version}.tar.gz").exists(), "the tarball is deleted after unpacking")
        assertEquals(zed.version, e.state.get("component.app.zed"))
        assertEquals(listOf("PREFLIGHT", "PACKAGES", "APPS", "FINALIZE"), e.events)
        assertTrue("libasound2t64" in aptLine(e.runner.scripts.single()) && "mesa-vulkan-drivers" in aptLine(e.runner.scripts.single()))
        assertFalse(e.addon().needsRepair())
    }

    @Test fun aNewerZedPinIsOfferedAsARepairAndReplacesTheTreeInOnePiece() {
        val e = Env(catalog()); e.addon().install(setOf("zed"))
        val newer = catalog { p, t -> if (p == "apps/zed.conf") t.replace("tarball.version=1.32.0", "tarball.version=1.33.0") else t }
        val a = e.addon(c = newer)
        assertTrue(a.needsRepair()); assertEquals(listOf("zed"), a.staleTarballApps().map { it.id })
        assertTrue(a.missingPackages().isEmpty(), "no apt work, only the tarball")
        val scriptsBefore = e.runner.scripts.size
        a.repair()
        assertEquals(scriptsBefore, e.runner.scripts.size, "no package manager run for a tarball update")
        assertEquals("zed 2", e.file("opt/androkern-apps/zed/zed.app/bin/zed").readText())
        assertFalse(e.file("opt/androkern-apps/zed.prev").exists())
        assertEquals("1.33.0", e.state.get("component.app.zed"))
        assertFalse(e.addon(c = newer).needsRepair())
    }

    @Test fun aBrokenUnpackLeavesTheOldZedInPlaceAndNoStaging() {
        val e = Env(catalog()); e.addon().install(setOf("zed"))
        val bad = Env(catalog(), Fake(brokenUnpack = true))
        // copy the good tree and state into the failing env
        File(e.layout.rootfs, "opt").copyRecursively(File(bad.layout.rootfs, "opt"))
        bad.store.update { s -> e.state.values.entries.fold(s) { acc, kv -> acc.with(kv.key, kv.value) } }
        val newer = catalog { p, t -> if (p == "apps/zed.conf") t.replace("tarball.version=1.32.0", "tarball.version=1.33.0") else t }
        assertFailsWith<AddonException> { bad.addon(c = newer).repair() }
        assertEquals("zed 1", File(bad.layout.rootfs, "opt/androkern-apps/zed/zed.app/bin/zed").readText())
        assertFalse(File(bad.layout.rootfs, "opt/androkern-apps/.zed.staging").exists())
        assertEquals("1.32.0", bad.state.get("component.app.zed"))
    }

    @Test fun removingZedDeletesItsTreeAndTheEmptyParent() {
        val e = Env(catalog()); e.addon().install(setOf("zed", "firefox"))
        e.addon().setApps(setOf("firefox"))
        assertFalse(e.file("opt/androkern-apps").exists())
        assertEquals(null, e.state.get("component.app.zed"))
        assertNotNull(e.state.get("addon.gui-xfce.apps"))
    }

    @Test fun aMissingZedTreeIsRepairedEvenWhenTheRecordLooksFine() {
        val e = Env(catalog()); e.addon().install(setOf("zed"))
        File(e.layout.rootfs, "opt/androkern-apps").deleteRecursively()
        assertTrue(e.addon().needsRepair())
        e.addon().repair()
        assertTrue(e.file("opt/androkern-apps/zed/zed.app/bin/zed").isFile)
    }
}
