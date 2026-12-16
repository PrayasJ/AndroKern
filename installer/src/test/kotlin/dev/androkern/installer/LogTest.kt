package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogTest {
    private fun store(max: Long = 512 * 1024, keep: Int = 3) = LogStore(File(tempRoot(), "logs"), max, keep, clock = { 1_000_000_000_000L })

    @Test fun writesTimestampedLinesAndTailReadsThemBack() {
        val s = store()
        s.i("boot", "start"); s.w("doctor", "low space")
        val t = s.tail()
        assertTrue(t.contains("2001-09-09T01:46:40.000Z I boot start"), t)
        assertTrue(t.contains(" W doctor low space"))
    }

    @Test fun secretsAndEmailsAreRedactedBeforeTheyAreWritten() {
        val s = store()
        s.i("x", "login password=hunter2 token: abc123 user a.b@example.com ok")
        val t = s.tail()
        assertFalse(t.contains("hunter2")); assertFalse(t.contains("abc123")); assertFalse(t.contains("example.com"))
        assertTrue(t.contains("password=<redacted>") && t.contains("<email>"))
    }

    @Test fun mirrorSinkSeesRedactedText() {
        val seen = mutableListOf<String>()
        val s = LogStore(File(tempRoot(), "l"), sink = { _, _, m -> seen += m })
        s.i("t", "secret=zzz")
        assertEquals(listOf("secret=<redacted>"), seen)
    }

    @Test fun rotationKeepsBoundedFilesAndNewestData() {
        val s = store(max = 200, keep = 2)
        repeat(100) { s.i("t", "line number $it padding padding padding") }
        val files = s.dir.listFiles()!!
        assertTrue(files.size <= 3, "files: ${files.map { it.name }}")
        assertTrue(s.tail().contains("line number 99"))
    }

    @Test fun tailIsBoundedAndStartsOnALineBoundary() {
        val s = store()
        repeat(200) { s.i("t", "message $it") }
        val t = s.tail(maxChars = 500)
        assertTrue(t.length <= 500)
        assertTrue(t.lines().first().matches(Regex("""\d{4}-.*""")), t.lines().first())
    }

    @Test fun clearRemovesLogs() {
        val s = store(); s.i("t", "a"); s.clear()
        assertEquals("", s.tail())
    }

    @Test fun reportContainsSectionsAndIsRedacted() {
        val r = BugReport.build(
            mapOf("device" to "Brave Ark", "owner" to "me@example.org"),
            Report(listOf(CheckResult("layout", Status.OK, "fine"))),
            AppState(1).with("boot.attempts", "0").with("api_key", "api_key=SECRETVALUE"),
            "line",
        )
        assertTrue(r.contains("== Doctor") && r.contains("[OK] layout: fine") && r.contains("== Log"))
        assertFalse(r.contains("SECRETVALUE")); assertFalse(r.contains("me@example.org"))
        assertTrue(r.contains("NOT sent anywhere"))
    }

    @Test fun urlsHomePathsAndAccountNamesNeverReachAReport() {
        val r = BugReport.build(
            mapOf("note" to "opened https://example.org/cb?token=abc123 from /home/alice/.config and /storage/emulated/0/DCIM/x.jpg"),
            null, AppState(1).with("account.user", "alice").with("account.shell", "zsh").with("boot.attempts", "0"),
            "E open ftp://host/path as /home/alice/x",
        )
        for (bad in listOf("abc123", "example.org", "alice", "DCIM", "ftp://")) assertFalse(r.contains(bad), "$bad leaked:\n$r")
        assertTrue(r.contains("boot.attempts=0") && r.contains("/home/<user>") && r.contains("<url>"))
    }
}
