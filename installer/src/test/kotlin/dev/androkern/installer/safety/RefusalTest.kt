package dev.androkern.installer.safety

import com.sun.net.httpserver.HttpServer
import dev.androkern.installer.AddonRunner
import dev.androkern.installer.DowngradeRefusedException
import dev.androkern.installer.InsufficientSpaceException
import dev.androkern.installer.InstallEvents
import dev.androkern.installer.InstallException
import dev.androkern.installer.InstallPlan
import dev.androkern.installer.InstallRequest
import dev.androkern.installer.InstallRunner
import dev.androkern.installer.InstallStage
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.net.ChecksumMismatchException
import dev.androkern.installer.net.DiskFullException
import dev.androkern.installer.net.DownloadException
import dev.androkern.installer.net.Downloader
import dev.androkern.installer.safety.Fixtures.USER
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Downgrade guard, low storage, and interrupted or corrupt downloads: the app must refuse early, clearly, and without touching data. */
class RefusalTest {
    private fun fresh(f: Fixtures.Fixture): Layout = Layout(File(tempRoot(), "data")).also { it.root.mkdirs(); f.populate(it) }
    private class Recorder : CommandRunner {
        val scripts = ArrayList<String>()
        override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
            scripts += cmd.argv.last()
            if ("/system/bin/tar" in cmd.argv) File(cmd.argv.last(), "usr/bin").also { it.mkdirs() }.resolve("bash").writeText("#!")
            return CommandResult(0, "", false)
        }
    }

    // --- downgrade guard -----------------------------------------------------------------------------------------------

    private val newer = Fixtures.Fixture("future-schema-99", 99) { l -> Fixtures.baseInstalled().populate(l); Fixtures.writeState(l, 99, "install.base" to "done", "account.user" to USER, "from.the.future" to "yes") }

    @Test fun stateFromANewerBuildStopsStartupWithoutAnyWriteAndOffersRecovery() {
        val l = fresh(newer)
        File(l.backups, "state-schema1-111.properties").writeText("schema=1\n")
        val before = Fixtures.treeHash(l.root); val listingBefore = Fixtures.listing(l.root)
        val out = assertIs<StartupCore.Outcome.TooNew>(StartupCore(l, StateStore.forApp(l), Journal(l.journalFile)).run())
        assertEquals(99, out.stored); assertEquals(1, out.supported)
        assertEquals(listOf("state-schema1-111.properties"), out.stateBackups.map { it.name }, "safe mode / backups are offered")
        assertTrue(out.homeExists, "the user's home can still be exported")
        assertEquals(before, Fixtures.treeHash(l.root), "not a single byte written")
        assertEquals(listingBefore, Fixtures.listing(l.root), "no file or directory created")
    }

    @Test fun nothingInTheInstallerWritesWhenTheStateIsNewer() {
        val l = fresh(newer); val before = Fixtures.treeHash(l.root); val run = Recorder()
        val c = Fixtures.catalog
        assertFailsWith<DowngradeRefusedException> { StateStore.forApp(l).update { it.with("x", "1") } }
        assertFailsWith<DowngradeRefusedException> { AddonRunner(l, StateStore(l), Journal(l.journalFile), c.guiXfce, emptySet(), File("/lib"), run, freeBytes = { 10L shl 30 }, apps = c.apps).install() }
        val withAddon = fresh(newer).also { StateStore(it).update { s -> s.with("addon.gui-xfce", "done") } }
        assertFailsWith<DowngradeRefusedException> { AddonRunner(withAddon, StateStore(withAddon), Journal(withAddon.journalFile), c.guiXfce, emptySet(), File("/lib"), run, freeBytes = { 10L shl 30 }, apps = c.apps).repair() }
        assertFailsWith<DowngradeRefusedException> { AddonRunner(withAddon, StateStore(withAddon), Journal(withAddon.journalFile), c.guiXfce, emptySet(), File("/lib"), run, freeBytes = { 10L shl 30 }, apps = c.apps).remove() }
        assertFailsWith<DowngradeRefusedException> {
            InstallRunner(l, StateStore(l), Journal(l.journalFile), InstallPlan(c.debian, c.zsh, c.bash, c.fonts), File("/lib"), run, Downloader())
                .run(InstallRequest(USER, "pw pw pw".toCharArray(), LoginShell.BASH))
        }
        assertTrue(run.scripts.isEmpty(), "no guest command ran")
        assertEquals(before, Fixtures.treeHash(l.root))
    }

    @Test fun aCorruptStateFileIsRefusedUntouchedAndBackupsAreOffered() {
        val l = fresh(Fixtures.baseInstalled()); l.stateFile.writeText("this is not\nkey value\n")
        File(l.backups, "state-schema1-5.properties").writeText("schema=1\n")
        val before = Fixtures.treeHash(l.root)
        val out = assertIs<StartupCore.Outcome.Corrupt>(StartupCore(l, StateStore.forApp(l), Journal(l.journalFile)).run())
        assertEquals(1, out.stateBackups.size)
        assertEquals(before, Fixtures.treeHash(l.root))
    }

    // --- low storage ---------------------------------------------------------------------------------------------------

    private fun installer(l: Layout, free: Long, run: CommandRunner = Recorder(), dl: Downloader = Downloader()): InstallRunner {
        val c = Fixtures.catalog
        return InstallRunner(l, StateStore.forApp(l), Journal(l.journalFile), InstallPlan(c.debian, c.zsh, c.bash, c.fonts), File("/lib"), run, dl, freeBytes = { free })
    }
    private fun req() = InstallRequest(USER, "hunter2 pass".toCharArray(), LoginShell.ZSH, installFonts = false)

    private class CountingDownloader : Downloader() {
        var calls = 0
        override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) { calls++ }
    }

    @Test fun installRefusesBeforeStartingWithAClearMessageAndLeavesNoTrace() {
        val l = fresh(Fixtures.phase1); val dl = CountingDownloader(); val run = Recorder()
        val ex = assertFailsWith<InsufficientSpaceException> { installer(l, free = 200L shl 20, run = run, dl = dl).run(req()) }
        assertTrue("Not enough free space" in ex.message!! && "MB" in ex.message!!, ex.message)
        assertTrue(ex.neededMb > 200 && ex.availableMb == 200L)
        assertEquals(0, dl.calls); assertTrue(run.scripts.isEmpty())
        assertEquals(null, StateStore(l).load().get("install.download"))
        assertTrue(Journal(l.journalFile).incomplete().isEmpty(), "the refusal is a closed operation, not a crash")
        assertTrue(l.rootfs.list().isNullOrEmpty())
    }

    @Test fun aResumeAfterAKillDuringUnpackingIsNotRefusedForSpaceItAlreadyHolds() {
        // Bug found by this suite: the space check always demanded download + unpacked size, even when the tarball (hundreds of
        // MB) was already on disk, so a resume on a nearly full device was refused although it needed only the unpacked size.
        val c = Fixtures.catalog; val l = fresh(Fixtures.phase1)
        val tarball = File(l.downloads, "debian-${c.debian.version}.tar.gz").also { it.parentFile.mkdirs() }
        java.io.RandomAccessFile(tarball, "rw").use { it.setLength(c.debian.rootfsSize) }
        val freeNow = (c.debian.diskMb + 64L + 20) * 1024 * 1024 // enough to unpack, not enough to also download again
        val dl = CountingDownloader()
        installer(l, free = freeNow, dl = dl).run(req())  // would throw InsufficientSpaceException before the fix
        assertEquals("done", StateStore(l).load().get("install.base"))
    }

    @Test fun addonInstallAndRepairRefuseBeforeTouchingAnything() {
        val c = Fixtures.catalog
        val l = fresh(Fixtures.baseInstalled()); val run = Recorder()
        val ex = assertFailsWith<InsufficientSpaceException> { AddonRunner(l, StateStore.forApp(l), Journal(l.journalFile), c.guiXfce, emptySet(), File("/lib"), run, freeBytes = { 150L shl 20 }, apps = c.apps).install() }
        assertTrue("Not enough free space" in ex.message!!)
        val r = fresh(Fixtures.addonAt(5, true)); val before = Fixtures.treeHash(r.root, skip = { it.startsWith("state/") })
        val ex2 = assertFailsWith<InsufficientSpaceException> { AddonRunner(r, StateStore.forApp(r), Journal(r.journalFile), c.guiXfce, emptySet(), File("/lib"), run, freeBytes = { 300L shl 20 }, apps = c.apps).repair() }
        assertTrue(ex2.neededMb > 300, "repair that adds Firefox needs room for it: ${ex2.neededMb}")
        assertTrue(run.scripts.isEmpty())
        assertEquals(before, Fixtures.treeHash(r.root, skip = { it.startsWith("state/") }), "rootfs and home untouched")
        assertTrue(Journal(r.journalFile).incomplete().isEmpty())
        assertEquals("5", StateStore(r).load().get("component.gui-xfce"))
    }

    // --- downloads -----------------------------------------------------------------------------------------------------

    private val body = ByteArray(600_000) { (it * 31 + it / 7).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private var server: HttpServer? = null
    @AfterTest fun stop() { server?.stop(0) }
    private fun serve(): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/f") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            val start = range?.let { Regex("""bytes=(\d+)-""").find(it)!!.groupValues[1].toInt() } ?: 0
            if (start >= body.size) { ex.sendResponseHeaders(416, -1); ex.close(); return@createContext }
            if (start > 0) { ex.responseHeaders.add("Content-Range", "bytes $start-${body.size - 1}/${body.size}"); ex.sendResponseHeaders(206, (body.size - start).toLong()) } else ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body, start, body.size - start) }
        }
        s.start(); server = s; return "http://127.0.0.1:${s.address.port}/f"
    }
    private fun dl() = Downloader(sleep = {}, allowInsecureForTests = true)

    @Test fun aDamagedPartialFileFromAnEarlierRunIsDiscardedAndDownloadedAgain() {
        // Bug found by this suite: a partial file whose bytes were damaged (data blocks that never reached the disk before a
        // power loss) made the resumed download fail its checksum, and the user had to retry by hand.
        val url = serve(); val dest = File(tempRoot(), "d/file.bin"); dest.parentFile.mkdirs()
        File(dest.path + ".part").writeBytes(ByteArray(250_000))           // right size for a resume, wrong content (zeros)
        dl().download(url, dest, sha, body.size.toLong())
        assertEquals(sha, Downloader.sha256Of(dest)); assertFalse(File(dest.path + ".part").exists())
    }

    @Test fun aCorruptDownloadNeverAppearsUnderItsFinalNameAndIsNotRetriedForever() {
        val url = serve(); val dest = File(tempRoot(), "d/file.bin")
        assertFailsWith<ChecksumMismatchException> { dl().download(url, dest, "0".repeat(64), body.size.toLong()) }
        assertFalse(dest.exists()); assertFalse(File(dest.path + ".part").exists())
    }

    @Test fun aServerThatKeepsCuttingTheConnectionEndsWithAClearErrorAndKeepsWhatItGot() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/f") { ex -> ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.write(body, 0, 1000); ex.responseBody.flush(); ex.close() }
        s.start(); server = s
        val dest = File(tempRoot(), "d/file.bin")
        val e = assertFailsWith<IOException> { dl().download("http://127.0.0.1:${s.address.port}/f", dest, sha, body.size.toLong()) }
        assertNotNull(e.message); assertFalse(dest.exists())
    }

    @Test fun anInterruptedBaseInstallDownloadFailsTheStageAndTheNextRunResumes() {
        val l = fresh(Fixtures.phase1)
        var corrupt = true
        val flaky = object : Downloader() {
            override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
                if (corrupt) throw ChecksumMismatchException(sha256, "bad")
                dest.parentFile!!.mkdirs(); dest.writeText("x")
            }
        }
        val run = object : CommandRunner {
            override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
                if ("/system/bin/tar" in cmd.argv) File(cmd.argv.last(), "usr/bin").also { it.mkdirs() }.resolve("bash").writeText("#!")
                return CommandResult(0, "", false)
            }
        }
        val ex = assertFailsWith<InstallException> { installer(l, 10L shl 30, run, flaky).run(req()) }
        assertEquals(InstallStage.DOWNLOAD, ex.stage)
        assertTrue(l.rootfs.list().isNullOrEmpty(), "nothing unpacked from a bad download")
        assertEquals(null, StateStore(l).load().get("install.download"))
        corrupt = false
        installer(l, 10L shl 30, run, flaky).run(req())
        assertEquals("done", StateStore(l).load().get("install.base"))
    }

    @Test fun diskFullWhileWritingIsRecognisedAndNotRetried() {
        assertTrue(Downloader.isDiskFull(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(Downloader.isDiskFull(IOException("Disk quota exceeded")))
        assertFalse(Downloader.isDiskFull(IOException("Connection reset")))
        val e = DiskFullException()
        assertFalse(e.retryable); assertTrue("free" in e.message!!.lowercase())
        assertIs<DownloadException>(e)
    }
}
