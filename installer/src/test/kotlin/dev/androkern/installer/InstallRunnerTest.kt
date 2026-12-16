package dev.androkern.installer

import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.net.Downloader
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallRunnerTest {
    private val catalogDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private val catalog = Catalog { File(catalogDir, it).readText() }

    /** Records every command and creates the files a real extraction would. */
    private class FakeRunner(val failOn: (Command) -> Boolean = { false }) : CommandRunner {
        val commands = mutableListOf<Command>()
        val stdins = mutableListOf<String?>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            commands += cmd; stdins += stdin
            if (failOn(cmd)) return CommandResult(1, "boom", false)
            if ("/system/bin/tar" in cmd.argv) {
                File(cmd.argv.last(), "usr/bin").also { it.mkdirs() }.resolve("bash").writeText("#!")
                File(cmd.argv.last(), "etc/skel").also { it.mkdirs() }.resolve(".bashrc").writeText("# skel")
            }
            return CommandResult(0, "", false)
        }
    }

    /** Writes placeholder bytes instead of fetching (checksum/resume behaviour is covered by DownloaderTest). */
    private class FakeDownloader : Downloader() {
        val urls = mutableListOf<String>()
        override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
            urls += url; dest.parentFile!!.mkdirs(); dest.writeText("x")
        }
    }

    private class Env(val catalog: Catalog, val runner: FakeRunner = FakeRunner(), val dl: FakeDownloader = FakeDownloader(),
                      var free: Long = 10L shl 30, var cancel: Boolean = false) {
        val layout = newLayout()
        val store = StateStore(File(layout.state, "state.json")).also { it.update { s -> s } }
        val journal = Journal(File(layout.state, "journal.log"))
        val events = mutableListOf<String>()
        fun runner(): InstallRunner = InstallRunner(
            layout, store, journal, InstallPlan(catalog.debian, catalog.zsh, catalog.bash, catalog.fonts), File("/lib"),
            runner, dl, object : InstallEvents { override fun stageStarted(stage: InstallStage) { events += stage.name } },
            freeBytes = { free }, cancelled = { cancel },
        )
    }

    private fun req(shell: LoginShell = LoginShell.ZSH, pw: String = "hunter2 pass") = InstallRequest("alice", pw.toCharArray(), shell, installFonts = true)

    @Test fun zshInstallRunsAllStagesInOrderAndRecordsState() {
        val e = Env(catalog); val r = req()
        e.runner().run(r)
        assertEquals(listOf("PREFLIGHT", "DOWNLOAD", "EXTRACT", "CONFIGURE", "PACKAGES", "ACCOUNT", "SHELL", "FINALIZE"), e.events)
        assertEquals("done", e.store.load().get("install.base"))
        assertEquals(catalog.debian.version, e.store.load().get("component.debian"))
        assertTrue("openssh-client" in catalog.debian.packages)
        assertTrue(e.runner.commands.any { c -> c.argv.any { "openssh-client" in it && "apt-get install" in it } })
        assertTrue(e.runner.commands.any { c -> c.argv.any { "usermod -aG sudo alice" in it } })
        assertEquals((catalog.debian.packages + catalog.zsh.packages).distinct().sorted().joinToString(","), e.store.load().get("component.debian.packages"))
        assertTrue(File(e.layout.rootfs, "usr/bin/bash").exists())
        assertTrue(File(e.layout.rootfs, "etc/resolv.conf").readText().contains("nameserver"))
        assertTrue(File(e.layout.rootfs, "usr/local/share/fonts/meslo-lgs-nf/MesloLGS NF Regular.ttf").exists())
        assertFalse(File(e.layout.downloads, "debian-${catalog.debian.version}.tar.gz").exists(), "tarball removed after extraction")
        assertTrue(r.password.all { it == '\u0000' }, "password wiped from memory")
    }

    @Test fun passwordReachesOnlyStdinOfTheAccountStep() {
        val e = Env(catalog); e.runner().run(req(pw = "S3cretValue"))
        val idx = e.runner.stdins.indexOfFirst { it != null }
        assertEquals("S3cretValue\n", e.runner.stdins[idx])
        assertEquals(1, e.runner.stdins.count { it != null })
        assertFalse(e.runner.commands.any { c -> c.argv.any { "S3cretValue" in it } || c.env.values.any { "S3cretValue" in it } })
        val logs = File(e.layout.state, "journal.log").readText()
        assertFalse(logs.contains("S3cretValue"))
    }

    @Test fun bashChoiceSkipsZshSetupAndFonts() {
        val e = Env(catalog); e.runner().run(req(LoginShell.BASH))
        assertTrue(e.runner.commands.none { c -> c.argv.any { "oh-my-zsh" in it } })
        assertTrue(e.dl.urls.none { "powerlevel10k-media" in it })
        assertEquals("done", e.store.load().get("install.base"))
    }

    @Test fun aFailureResumesAtThatStageWithoutRedoingEarlierOnes() {
        var failApt = true
        val e = Env(catalog, FakeRunner { c -> failApt && c.argv.any { it.contains("apt-get install") } })
        assertFailsWith<InstallException> { e.runner().run(req()) }
        assertEquals("done", e.store.load().get("install.extract"))
        assertEquals(null, e.store.load().get("install.packages"))
        val tarsBefore = e.runner.commands.count { "/system/bin/tar" in it.argv }; val rootfsUrl = catalog.debian.rootfsUrl
        failApt = false; e.events.clear()
        e.runner().run(req())
        assertEquals(listOf("PREFLIGHT", "PACKAGES", "ACCOUNT", "SHELL", "FINALIZE"), e.events)
        assertEquals(tarsBefore, e.runner.commands.count { "/system/bin/tar" in it.argv }, "no second extraction")
        assertEquals(1, e.dl.urls.count { it == rootfsUrl }, "rootfs downloaded once, not again on resume")
        assertEquals("done", e.store.load().get("install.base"))
    }

    @Test fun notEnoughSpaceFailsBeforeDownloadingAnything() {
        val e = Env(catalog, free = 100L * 1024 * 1024)
        val ex = assertFailsWith<InsufficientSpaceException> { e.runner().run(req()) }
        assertTrue(ex.neededMb > 100)
        assertTrue(e.dl.urls.isEmpty())
    }

    @Test fun cancelStopsBetweenStagesAndResumeFinishes() {
        val e = Env(catalog); e.cancel = true
        assertFailsWith<InstallException> { e.runner().run(req()) }
        assertTrue(e.dl.urls.isEmpty())
        e.cancel = false; e.runner().run(req())
        assertEquals("done", e.store.load().get("install.base"))
    }

    @Test fun anArchiveWithoutBashIsRejectedAndLeavesRootfsUntouched() {
        val e = Env(catalog)
        // runner that "extracts" nothing
        val empty = object : CommandRunner { override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit) = CommandResult(0, "", false) }
        val r = InstallRunner(e.layout, e.store, e.journal, InstallPlan(catalog.debian, catalog.zsh, catalog.bash, catalog.fonts), File("/lib"), empty, e.dl)
        assertFailsWith<InstallException> { r.run(req()) }
        assertFalse(File(e.layout.rootfs, "usr/bin/bash").exists())
        assertEquals(null, e.store.load().get("install.extract"))
    }

    @Test fun invalidCredentialsAreRejectedUpFront() {
        val e = Env(catalog)
        assertFailsWith<IllegalArgumentException> { e.runner().run(InstallRequest("Root!", "pw".toCharArray(), LoginShell.BASH)) }
        assertFailsWith<IllegalArgumentException> { e.runner().run(InstallRequest("alice", "".toCharArray(), LoginShell.BASH)) }
        assertTrue(e.dl.urls.isEmpty())
    }

    @Test fun aFreshHomeIsFilledFromSkeleton() {
        val e = Env(catalog); e.runner().run(req(LoginShell.BASH))
        assertEquals("# skel", File(e.layout.home, "alice/.bashrc").readText())
    }

    @Test fun existingHomeIsNeverTouchedByTheInstall() {
        val e = Env(catalog); File(e.layout.home, "alice").mkdirs(); File(e.layout.home, "alice/notes.txt").writeText("keep")
        e.runner().run(req())
        assertEquals("keep", File(e.layout.home, "alice/notes.txt").readText())
    }

    @Test fun repairInstallsMissingBasePackagesAndKeepsTheHome() {
        val e = Env(catalog); e.runner().run(req(LoginShell.BASH))
        File(e.layout.home, "alice/notes.txt").writeText("keep")
        e.store.update { it.with("component.debian.packages", null) }
        val before = e.runner.commands.size
        e.runner().repairBase()
        val scripts = e.runner.commands.drop(before).map { it.argv.last() }
        assertTrue(scripts.any { "apt-get install" in it && "openssh-client" in it && "sudo" in it }, scripts.joinToString("\n---\n"))
        assertTrue(scripts.any { "usermod -aG sudo alice" in it && "chpasswd" !in it })
        assertEquals("keep", File(e.layout.home, "alice/notes.txt").readText())
        assertTrue("openssh-client" in e.store.load().get("component.debian.packages")!!)

        File(e.layout.rootfs, "usr/bin/ssh").writeText("ssh")
        File(e.layout.rootfs, "usr/bin/sudo").writeText("sudo")
        val again = e.runner.commands.size
        e.runner().repairBase()
        val second = e.runner.commands.drop(again).map { it.argv.last() }
        assertTrue(second.none { "apt-get install" in it }, second.joinToString())
        assertTrue(second.any { "usermod -aG sudo alice" in it })
        assertEquals("keep", File(e.layout.home, "alice/notes.txt").readText())
    }

    @Test fun extractionIsInPlaceAndAHalfExtractedTreeIsRedone() {
        val e = Env(catalog)
        // a previous run died mid-extraction: bash exists but there is no completion marker
        File(e.layout.rootfs, "usr/bin").mkdirs(); File(e.layout.rootfs, "usr/bin/bash").writeText("partial"); File(e.layout.rootfs, "junk").writeText("x")
        e.runner().run(req(LoginShell.BASH))
        val tar = e.runner.commands.single { "/system/bin/tar" in it.argv }
        assertEquals(e.layout.rootfs.path, tar.argv.last(), "extracted directly into the final rootfs path")
        assertFalse(File(e.layout.rootfs, "junk").exists(), "stale partial content removed")
        assertTrue(File(e.layout.rootfs, ".androkern-extracted").exists())
    }
}
