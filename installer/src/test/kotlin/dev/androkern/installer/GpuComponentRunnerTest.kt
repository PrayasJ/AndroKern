package dev.androkern.installer

import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.catalog.CatalogException
import dev.androkern.installer.catalog.ConfFile
import dev.androkern.installer.catalog.GpuComponent
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.net.DownloadException
import dev.androkern.installer.net.Downloader
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpuComponentRunnerTest {
    private val catalogDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private val catalog = Catalog { File(catalogDir, it).readText() }
    private val comp get() = catalog.gpuMesa

    /** Plays the part of proot + tar: lays out the package the tarball would contain, with VERSION text [versionText]. */
    private class FakeTar(var versionText: String, val exit: Int = 0) : CommandRunner {
        val commands = mutableListOf<Command>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            commands += cmd
            if (exit != 0) return CommandResult(exit, "tar: error", false)
            val dir = File(cmd.argv.last(), "opt/androkern-gpu")
            File(dir, "lib").mkdirs(); File(dir, "share/vulkan/icd.d").mkdirs()
            File(dir, "VERSION").writeText(versionText)
            File(dir, "lib/libvulkan_freedreno.so").writeText("lib $versionText")
            File(dir, "share/vulkan/icd.d/freedreno_icd.aarch64.json").writeText("{}")
            return CommandResult(0, "", false)
        }
    }

    private class FakeDownloader(val fail: DownloadException? = null) : Downloader() {
        val urls = mutableListOf<String>()
        override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
            urls += url
            fail?.let { throw it }
            dest.parentFile!!.mkdirs(); dest.writeText("tarball"); progress(1, 1)
        }
    }

    private inner class Env(val tar: FakeTar = FakeTar("mesa 26.2.8-androkern"), val dl: FakeDownloader = FakeDownloader(), var free: Long = 10L shl 30, addon: Boolean = true) {
        val layout = newLayout()
        val store = StateStore(File(layout.state, "state.json")).also { st -> st.update { if (addon) it.with("addon.gui-xfce", "done") else it } }
        val events = mutableListOf<String>()
        val gpuDir = File(layout.rootfs, "opt/androkern-gpu")
        fun runner(override: String? = null, c: GpuComponent = comp) = GpuComponentRunner(
            layout, store, Journal(File(layout.state, "journal.log")), c, File("/lib"), tar, dl,
            object : GpuEvents { override fun stageStarted(stage: GpuStage) { events += stage.name } },
            freeBytes = { free }, urlOverride = override)
    }

    @Test fun theCatalogEntryParsesAndPinsTheTarball() {
        assertEquals("gpu-mesa", comp.id)
        assertEquals("/opt/androkern-gpu", comp.extractTo)
        assertTrue(comp.url.startsWith("https://") && comp.url.endsWith(".tar.gz"))
        assertEquals(64, comp.sha256.length)
    }

    @Test fun badCatalogEntriesAreRejected() {
        fun conf(extra: String) = ConfFile.parse(File(catalogDir, "components/gpu-mesa.conf").readText().lines().filter { !it.startsWith("extract.to") && !it.startsWith("url=") }.joinToString("\n") + "\n" + extra)
        assertFailsWith<CatalogException> { GpuComponent.parse(conf("extract.to=/usr\nurl=https://x.test/a.tar.gz")) }
        assertFailsWith<CatalogException> { GpuComponent.parse(conf("extract.to=/opt/a/b\nurl=https://x.test/a.tar.gz")) }
        assertFailsWith<CatalogException> { GpuComponent.parse(conf("extract.to=/opt/../etc\nurl=https://x.test/a.tar.gz")) }
        assertFailsWith<CatalogException> { GpuComponent.parse(conf("extract.to=/opt/androkern-gpu\nurl=http://x.test/a.tar.gz")) }
    }

    @Test fun installDownloadsUnpacksSwapsAndRecordsTheVersion() {
        val e = Env(); e.runner().install()
        assertEquals(listOf("PREFLIGHT", "DOWNLOAD", "EXTRACT", "SWAP", "FINALIZE"), e.events)
        assertEquals(listOf(comp.url), e.dl.urls)
        assertTrue(e.gpuDir.resolve("VERSION").readText().contains("26.2.8"))
        assertEquals("26.2.8", e.store.load().get("component.gpu-mesa"))
        assertFalse(File(e.gpuDir.path + ".prev").exists())
        assertFalse(File(e.layout.rootfs, "opt/.gpu-mesa.staging").exists())
        assertTrue("/system/bin/tar" in e.tar.commands.single().argv)
    }

    @Test fun installingTwiceDoesNothingTheSecondTime() {
        val e = Env(); e.runner().install(); e.runner().install()
        assertEquals(1, e.dl.urls.size)
    }

    @Test fun needsTheDesktopAddonFirst() {
        val e = Env(addon = false)
        assertFailsWith<GpuException> { e.runner().install() }
        assertTrue(e.dl.urls.isEmpty())
    }

    @Test fun notEnoughSpaceFailsBeforeDownloading() {
        val e = Env(free = 20L shl 20)
        assertFailsWith<InsufficientSpaceException> { e.runner().install() }
        assertTrue(e.dl.urls.isEmpty())
    }

    @Test fun aMissingReleaseAssetGivesAClearRetryableMessage() {
        val e = Env(dl = FakeDownloader(DownloadException("HTTP 404 for ${comp.url}", retryable = false)))
        val ex = assertFailsWith<GpuAssetMissingException> { e.runner().install() }
        assertTrue("not published yet" in ex.message!! && "software rendering" in ex.message!!)
        assertNull(e.store.load().get("component.gpu-mesa"))
        // the asset appears later: the same state installs
        val e2 = Env(); e2.runner().install(); assertTrue(e2.gpuDir.exists())
    }

    @Test fun otherDownloadFailuresPassThrough() {
        val e = Env(dl = FakeDownloader(DownloadException("HTTP 500", retryable = true)))
        assertFailsWith<DownloadException> { e.runner().install() }
        assertFalse(e.gpuDir.exists())
    }

    @Test fun aPackageWithTheWrongVersionIsRejectedAndTheOldOneStaysInPlace() {
        val e = Env(); e.runner().install()
        val old = e.gpuDir.resolve("lib/libvulkan_freedreno.so").readText()
        val bad = Env(tar = FakeTar("mesa 25.0.0-androkern")); // a different tree, same layout
        bad.gpuDir.resolve("lib").mkdirs(); bad.gpuDir.resolve("VERSION").writeText("mesa 25.0.0 previous"); bad.gpuDir.resolve("lib/keep").writeText("keep")
        assertFailsWith<GpuException> { bad.runner().install() }
        assertEquals("keep", bad.gpuDir.resolve("lib/keep").readText())
        assertNull(bad.store.load().get("component.gpu-mesa"))
        assertFalse(File(bad.layout.rootfs, "opt/.gpu-mesa.staging").exists())
        assertTrue(old.isNotEmpty())
    }

    @Test fun aFailedUnpackLeavesNoStagingAndNoState() {
        val e = Env(tar = FakeTar("x", exit = 2))
        assertFailsWith<GpuException> { e.runner().install() }
        assertFalse(File(e.layout.rootfs, "opt/.gpu-mesa.staging").exists())
        assertNull(e.store.load().get("component.gpu-mesa"))
    }

    @Test fun anUpdateReplacesTheOldTreeAndDropsThePreviousOne() {
        val e = Env(); e.runner().install()
        e.gpuDir.resolve("OLD-ONLY").writeText("old")
        e.store.update { it.with("component.gpu-mesa", "26.1.0") }
        assertTrue(e.runner().needsUpdate)
        e.runner().install()
        assertFalse(e.gpuDir.resolve("OLD-ONLY").exists())
        assertFalse(File(e.gpuDir.path + ".prev").exists())
        assertFalse(e.runner().needsUpdate)
        assertEquals("26.2.8", e.store.load().get("component.gpu-mesa"))
    }

    @Test fun recoverPutsThePreviousVersionBackAfterAnInterruptedSwap() {
        val e = Env()
        val prev = File(e.gpuDir.path + ".prev"); prev.resolve("lib").mkdirs(); prev.resolve("VERSION").writeText("mesa 26.2.8"); prev.resolve("lib/a").writeText("a")
        File(e.layout.rootfs, "opt/.gpu-mesa.staging").mkdirs()
        e.runner().recover()
        assertTrue(e.gpuDir.resolve("lib/a").exists())
        assertFalse(prev.exists())
        assertFalse(File(e.layout.rootfs, "opt/.gpu-mesa.staging").exists())
    }

    @Test fun removeDeletesOnlyTheGpuDirectoryAndTheStateKey() {
        val e = Env(); e.runner().install()
        File(e.gpuDir, "lib/link").toPath().let { java.nio.file.Files.createSymbolicLink(it, File("libvulkan_freedreno.so").toPath()) }
        val outside = File(e.layout.rootfs, "opt/androkern/bin/session").also { it.parentFile!!.mkdirs(); it.writeText("keep") }
        val home = File(e.layout.home, "alice/notes.txt").also { it.parentFile!!.mkdirs(); it.writeText("mine") }
        e.runner().remove()
        assertFalse(e.gpuDir.exists())
        assertNull(e.store.load().get("component.gpu-mesa"))
        assertEquals("keep", outside.readText()); assertEquals("mine", home.readText())
        assertEquals(null, e.runner().installedVersion)
    }

    @Test fun theDeveloperOverrideFetchesALocalFileWithoutTheDownloaderOrChecksum() {
        val e = Env()
        val local = File(e.layout.tmp, "local-mesa.tar.gz").also { it.parentFile!!.mkdirs(); it.writeText("my own build") }
        e.runner(override = local.toURI().toString()).install()
        assertTrue(e.dl.urls.isEmpty())
        assertTrue(e.gpuDir.resolve("VERSION").exists())
    }

    @Test fun theOverrideRejectsOtherSchemes() {
        val e = Env()
        assertFailsWith<GpuException> { e.runner(override = "ftp://example.test/x.tar.gz").install() }
    }
}
