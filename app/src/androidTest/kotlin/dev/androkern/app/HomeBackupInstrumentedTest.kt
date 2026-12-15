package dev.androkern.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.androkern.installer.BackupException
import dev.androkern.installer.HomeBackup
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** The backup engine against the real /system/bin/tar (toybox), not the host's. */
class HomeBackupInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun layout(name: String) = Layout(File(ctx.filesDir, "bk-$name").also { it.deleteRecursively(); it.mkdirs() }).also { it.ensure() }
    private fun engine(l: Layout) = HomeBackup(l, Journal(File(l.state, "journal.log")))

    @Test fun roundTripThroughToyboxTar() {
        val a = layout("a")
        File(a.home, "u/docs").mkdirs(); File(a.home, "u/docs/n.txt").writeText("hello"); File(a.home, "u/empty").mkdirs()
        Files.createSymbolicLink(File(a.home, "u/link").toPath(), File("docs/n.txt").toPath())
        val out = ByteArrayOutputStream(); val res = engine(a).create(out)
        assertTrue(res.bytes > 0 && res.sha256.length == 64)

        val b = layout("b"); File(b.home, "old.txt").writeText("old")
        engine(b).restore(ByteArrayInputStream(out.toByteArray()))
        assertEquals("hello", File(b.home, "u/docs/n.txt").readText())
        assertTrue(File(b.home, "u/empty").isDirectory)
        assertTrue(Files.isSymbolicLink(File(b.home, "u/link").toPath()))
        assertEquals("old", File(b.root, "home.before-restore/old.txt").readText())
        a.root.deleteRecursively(); b.root.deleteRecursively()
    }

    @Test fun garbageAndCorruptArchivesAreRejectedWithoutTouchingHome() {
        val a = layout("c"); File(a.home, "keep.txt").writeText("keep")
        var threw = false
        try { engine(a).restore(ByteArrayInputStream("not a backup at all".toByteArray())) } catch (e: BackupException) { threw = true }
        assertTrue(threw)
        val src = layout("d"); File(src.home, "x.txt").writeText("x".repeat(5000))
        val out = ByteArrayOutputStream(); engine(src).create(out)
        val bytes = out.toByteArray(); for (i in 25 until bytes.size - 25) bytes[i] = (bytes[i] + 1).toByte()
        threw = false
        try { engine(a).restore(ByteArrayInputStream(bytes)) } catch (e: BackupException) { threw = true }
        assertTrue(threw)
        assertEquals("keep", File(a.home, "keep.txt").readText())
        assertFalse(File(a.root, "home.before-restore").exists())
        a.root.deleteRecursively(); src.root.deleteRecursively()
    }
}
