package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JournalTest {
    private fun journal() = Journal(File(tempRoot(), "j.log"))

    @Test fun committedAndAbortedOperationsAreNotIncomplete() {
        val j = journal()
        j.begin("a", "install"); j.step("a", "download"); j.commit("a")
        j.begin("b", "migrate"); j.abort("b", "boom")
        assertTrue(j.incomplete().isEmpty())
    }

    @Test fun interruptedOperationIsFoundWithItsSteps() {
        val j = journal()
        j.begin("a", "install"); j.step("a", "download"); j.step("a", "verify")
        val open = j.incomplete()
        assertEquals(1, open.size)
        assertEquals("install", open[0].name)
        assertEquals(listOf("download", "verify"), open[0].steps)
    }

    @Test fun truncatedTrailingLineFromACrashIsIgnored() {
        val f = File(tempRoot(), "j.log")
        val j = Journal(f)
        j.begin("a", "install")
        f.appendText("17000\tSTEP\ta\tdownlo") // crash mid-append, no newline, too few fields
        assertEquals(listOf<String>(), j.incomplete().single().steps)
    }

    @Test fun namesWithTabsAndNewlinesRoundTrip() {
        val j = journal()
        j.begin("a", "we\tird\nname\\x")
        assertEquals("we\tird\nname\\x", j.incomplete().single().name)
    }

    @Test fun compactKeepsOnlyOpenOperations() {
        val j = journal()
        j.begin("a", "old"); j.commit("a")
        j.begin("b", "open"); j.step("b", "s1")
        j.compact()
        assertEquals(2, j.entries().size)
        assertEquals("open", j.incomplete().single().name)
    }
}
