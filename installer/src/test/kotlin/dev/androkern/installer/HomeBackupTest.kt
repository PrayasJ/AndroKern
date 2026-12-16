package dev.androkern.installer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Uses the host's tar (the app uses /system/bin/tar); the logic under test is ours. */
class HomeBackupTest {
    private fun backup(layout: Layout) = HomeBackup(layout, Journal(File(layout.state, "journal.log")), tar = "tar")

    private fun populate(layout: Layout) {
        File(layout.home, "alice/docs").mkdirs()
        File(layout.home, "alice/docs/note.txt").writeText("hello")
        File(layout.home, "alice/.zshrc").writeText("# mine")
        File(layout.home, "alice/empty").mkdirs()
        Files.createSymbolicLink(File(layout.home, "alice/link").toPath(), File("docs/note.txt").toPath())
    }

    @Test fun backupThenRestoreIntoAnotherInstallReproducesTheFiles() {
        val a = newLayout(); populate(a)
        val out = ByteArrayOutputStream()
        val res = backup(a).create(out)
        assertEquals(out.size().toLong(), res.bytes)
        assertEquals(64, res.sha256.length)

        val b = newLayout(); File(b.home, "old.txt").writeText("old")
        backup(b).restore(ByteArrayInputStream(out.toByteArray()))
        assertEquals("hello", File(b.home, "alice/docs/note.txt").readText())
        assertEquals("# mine", File(b.home, "alice/.zshrc").readText())
        assertTrue(File(b.home, "alice/empty").isDirectory)
        assertTrue(Files.isSymbolicLink(File(b.home, "alice/link").toPath()))
        assertEquals("old", File(b.root, "home.before-restore/old.txt").readText(), "the previous home is kept")
        assertFalse(File(b.home, "old.txt").exists())
    }

    @Test fun aCorruptBackupIsRejectedAndTheCurrentHomeIsUntouched() {
        val a = newLayout(); populate(a)
        val out = ByteArrayOutputStream(); backup(a).create(out)
        val bytes = out.toByteArray(); for (i in 20 until bytes.size - 20) bytes[i] = (bytes[i] + 1).toByte()
        val b = newLayout(); File(b.home, "keep.txt").writeText("keep")
        assertFailsWith<BackupException> { backup(b).restore(ByteArrayInputStream(bytes)) }
        assertEquals("keep", File(b.home, "keep.txt").readText())
        assertFalse(File(b.root, "home.before-restore").exists())
    }

    @Test fun notABackupAtAllIsRejected() {
        val b = newLayout(); File(b.home, "keep.txt").writeText("keep")
        assertFailsWith<BackupException> { backup(b).restore(ByteArrayInputStream("hello".toByteArray())) }
        assertEquals("keep", File(b.home, "keep.txt").readText())
    }

    @Test fun pathsThatEscapeTheHomeAreRejected() {
        val work = tempRoot(); File(work, "x").writeText("pwn")
        val evil = File(work, "evil.tar.gz")
        val p = ProcessBuilder("tar", "-czPf", evil.absolutePath, File(work, "x").absolutePath).start(); assertEquals(0, p.waitFor())
        val b = newLayout(); File(b.home, "keep.txt").writeText("keep")
        val e = assertFailsWith<BackupException> { backup(b).restore(evil.inputStream()) }
        assertTrue("unsafe path" in e.message!!, e.message)
        assertEquals("keep", File(b.home, "keep.txt").readText())
    }

    @Test fun deletingThePreviousHomeFreesIt() {
        val a = newLayout(); populate(a)
        val out = ByteArrayOutputStream(); backup(a).create(out)
        val b = newLayout(); File(b.home, "old.txt").writeText("old")
        val hb = backup(b); hb.restore(ByteArrayInputStream(out.toByteArray()))
        assertTrue(hb.previousHome.exists()); hb.deletePreviousHome(); assertFalse(hb.previousHome.exists())
    }

    @Test fun aWrongExpectedChecksumStopsTheRestoreBeforeAnythingChanges() {
        val a = newLayout(); populate(a)
        val out = ByteArrayOutputStream(); val res = backup(a).create(out)
        val b = newLayout(); File(b.home, "keep.txt").writeText("keep")
        val e = assertFailsWith<BackupException> { backup(b).restore(ByteArrayInputStream(out.toByteArray()), expectedSha256 = "0".repeat(64)) }
        assertTrue("checksum" in e.message!!)
        assertEquals("keep", File(b.home, "keep.txt").readText())
        backup(b).restore(ByteArrayInputStream(out.toByteArray()), expectedSha256 = res.sha256.uppercase())
        assertEquals("hello", File(b.home, "alice/docs/note.txt").readText())
    }

    @Test fun anArchiveThatWritesThroughItsOwnSymlinkIsRejectedAndNothingIsWritten() {
        val work = tempRoot(); val outside = File(work, "outside").also { it.mkdirs() }
        val src = File(work, "src").also { it.mkdirs() }
        Files.createSymbolicLink(File(src, "esc").toPath(), outside.toPath())
        val first = File(work, "a.tar"); val second = File(work, "b.tar")
        File(work, "pay").mkdirs(); File(work, "pay/esc").mkdirs(); File(work, "pay/esc/evil.txt").writeText("pwn")
        assertEquals(0, ProcessBuilder("tar", "-cf", first.path, "-C", src.path, "esc").start().waitFor())
        assertEquals(0, ProcessBuilder("tar", "-cf", second.path, "-C", File(work, "pay").path, "esc/evil.txt").start().waitFor())
        // concatenated tars without the end-of-archive blocks of the first: strip its trailing zero blocks
        val a = first.readBytes(); var end = a.size; while (end >= 512 && a.copyOfRange(end - 512, end).all { it == 0.toByte() }) end -= 512
        val evil = File(work, "evil.tar.gz")
        java.util.zip.GZIPOutputStream(evil.outputStream()).use { it.write(a, 0, end); it.write(second.readBytes()) }
        val b = newLayout(); File(b.home, "keep.txt").writeText("keep")
        val e = assertFailsWith<BackupException> { backup(b).restore(evil.inputStream()) }
        assertTrue("symlink" in e.message!!, e.message)
        assertFalse(File(outside, "evil.txt").exists())
        assertEquals("keep", File(b.home, "keep.txt").readText())
    }
}
