package dev.androkern.app.setup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupTextTest {
    @Test fun sizesAndProgress() {
        assertEquals("84 MB", BackupText.size(84_300_000)); assertEquals("512 KB", BackupText.size(512_000))
        assertEquals("53 of 84 MB", BackupText.progress(53_000_000, 84_000_000, false))
        assertEquals("53 MB so far", BackupText.progress(53_000_000, 0, false))
        assertEquals("53 MB read", BackupText.progress(53_000_000, 0, true))
        assertEquals("a1b2c3\u20269f3e", BackupText.shortSha("a1b2c3" + "0".repeat(52) + "9f3e")); assertEquals("abc", BackupText.shortSha("abc"))
    }

    @Test fun lastBackupWording() {
        val day = 86_400_000L; val now = 100 * day
        assertNull(BackupText.lastBackup(now, 0))
        assertEquals("today", BackupText.lastBackup(now, now - 1000)); assertEquals("yesterday", BackupText.lastBackup(now, now - day))
        assertEquals("13 days ago", BackupText.lastBackup(now, now - 13 * day)); assertEquals("3 weeks ago", BackupText.lastBackup(now, now - 21 * day))
        assertEquals("3 months ago", BackupText.lastBackup(now, now - 90 * day)); assertEquals("today", BackupText.lastBackup(now, now + day), "a clock set back is not negative")
    }

    @Test fun failureWording() {
        val b = BackupText.failure(false, "The destination is full.")
        assertEquals("Backup failed", b.title); assertTrue(b.body.endsWith("Nothing was changed on this device."))
        assertEquals("Restore failed", BackupText.failure(true, "x").title)
    }

    @Test fun countingStreamsCountAndCancel() {
        var seen = 0L; var stop = false
        val sink = ByteArrayOutputStream()
        val out = CountingOut(sink, { seen = it }, { stop })
        out.write(ByteArray(10)); out.write(1); assertEquals(11, seen); assertEquals(11, sink.size())
        stop = true; assertFailsWith<BackupCancelled> { out.write(ByteArray(3)) }; assertEquals(11, sink.size())
        stop = false; var read = 0L
        val inp = CountingIn(ByteArrayInputStream(ByteArray(100)), { read = it }, { stop })
        assertEquals(100, inp.readBytes().size); assertEquals(100, read)
        stop = true; assertFailsWith<BackupCancelled> { inp.read() }
    }
}
