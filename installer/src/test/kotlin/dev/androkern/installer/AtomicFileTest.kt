package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AtomicFileTest {
    @Test fun writesAndReplaces() {
        val f = File(tempRoot(), "a.txt")
        AtomicFile.writeText(f, "one")
        AtomicFile.writeText(f, "two")
        assertEquals("two", f.readText())
        assertEquals(listOf("a.txt"), f.parentFile.list()!!.toList(), "no temp files left behind")
    }

    @Test fun cleanupRemovesInterruptedTemps() {
        val d = tempRoot()
        File(d, ".a.txt.tmp-1-2").writeText("partial")
        File(d, "keep.txt").writeText("x")
        assertEquals(1, AtomicFile.cleanupTemps(d))
        assertTrue(File(d, "keep.txt").exists())
    }

    @Test fun fileIsNeverPartialWhenWriterIsKilled() {
        val f = File(tempRoot(), "state.bin")
        AtomicFile.writeText(f, "seed\n${"seed".hashCode()}\n")
        val java = File(System.getProperty("java.home"), "bin/java").path
        repeat(6) { round ->
            val p = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "dev.androkern.installer.AtomicWriterMainKt", f.path)
                .redirectErrorStream(true).start()
            Thread.sleep(300L + round * 70)
            p.destroyForcibly().waitFor() // SIGKILL
            val lines = f.readText().lines()
            val payload = lines[0]
            val sum = lines[1]
            assertTrue(payload == "seed" || payload.startsWith("v"), "round $round: unexpected content start")
            assertEquals(payload.hashCode().toString(), sum, "round $round: file content is torn")
            AtomicFile.cleanupTemps(f.parentFile)
        }
    }
}
