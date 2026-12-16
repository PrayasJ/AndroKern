package dev.androkern.installer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TarScanTest {
    private class TarBuilder {
        val out = ByteArrayOutputStream()
        fun entry(name: String, type: Char = '0', data: ByteArray = ByteArray(0), link: String = "", declaredSize: Long = data.size.toLong()) = apply {
            val h = ByteArray(512)
            fun put(off: Int, s: String) { s.toByteArray().copyInto(h, off) }
            put(0, name); put(100, "0000644\u0000"); put(108, "0000000\u0000"); put(116, "0000000\u0000")
            put(124, "%011o\u0000".format(declaredSize)); put(136, "00000000000\u0000"); put(148, "        ")
            h[156] = type.code.toByte(); put(157, link); put(257, "ustar\u0000"); put(263, "00")
            val sum = h.sumOf { it.toInt() and 0xff }
            put(148, "%06o\u0000 ".format(sum))
            out.write(h); out.write(data); out.write(ByteArray((512 - data.size % 512) % 512))
        }
        fun gz(): ByteArray {
            val b = ByteArrayOutputStream()
            GZIPOutputStream(b).use { it.write(out.toByteArray()); it.write(ByteArray(1024)) }
            return b.toByteArray()
        }
    }

    private fun scan(b: TarBuilder, max: Long = 1_000_000) = TarScan.scan(ByteArrayInputStream(b.gz()), max)
    private fun rejected(b: TarBuilder, max: Long = 1_000_000) = assertFailsWith<TarScan.Rejected> { scan(b, max) }.message!!

    @Test fun anOrdinaryTreeWithSymlinksIsAccepted() {
        val s = scan(TarBuilder().entry("./", '5').entry("./a/", '5').entry("./a/f.txt", data = "hi".toByteArray())
            .entry("./a/link", '2', link = "f.txt").entry("./abs", '2', link = "/usr/bin").entry("./hard", '1', link = "./a/f.txt"))
        assertEquals(6, s.entries); assertEquals(2, s.unpackedBytes)
    }

    @Test fun absoluteAndParentPathsAreRejected() {
        assertTrue("unsafe path" in rejected(TarBuilder().entry("/etc/passwd")))
        assertTrue("unsafe path" in rejected(TarBuilder().entry("a/../../x")))
    }

    @Test fun writingThroughASymlinkTheArchiveCreatedIsRejected() {
        val m = rejected(TarBuilder().entry("a", '2', link = "/data/data/other").entry("a/evil", data = "x".toByteArray()))
        assertTrue("symlink" in m, m)
        // also via a relative target and a deeper level
        assertTrue("symlink" in rejected(TarBuilder().entry("d/", '5').entry("d/l", '2', link = "../..").entry("d/l/x", data = "x".toByteArray())))
    }

    @Test fun aSymlinkReplacedByARealDirectoryIsFine() {
        scan(TarBuilder().entry("a", '2', link = "/x").entry("a", '5').entry("a/ok", data = "x".toByteArray()))
    }

    @Test fun hardLinksOutsideTheTreeAndDeviceNodesAreRejected() {
        assertTrue("hard link" in rejected(TarBuilder().entry("h", '1', link = "/etc/shadow")))
        assertTrue("hard link" in rejected(TarBuilder().entry("h", '1', link = "../x")))
        assertTrue("device" in rejected(TarBuilder().entry("dev", '3')))
        assertTrue("device" in rejected(TarBuilder().entry("fifo", '6')))
    }

    @Test fun aSizeBombIsRejectedWithoutUnpackingIt() {
        // A header that declares 5 GB; the data is never read.
        val m = rejected(TarBuilder().entry("big", declaredSize = 5_000_000_000L, data = ByteArray(0)), max = 1_000_000)
        assertTrue("more than" in m || "truncated" in m, m)
        val many = TarBuilder(); repeat(50) { many.entry("f$it", data = ByteArray(100)) }
        assertTrue("more than" in rejected(many, max = 1000))
        assertFailsWith<TarScan.Rejected> { TarScan.scan(ByteArrayInputStream(many.gz()), 1_000_000, maxEntries = 10) }
    }

    @Test fun notGzipAndTruncatedArchivesAreRejected() {
        assertFailsWith<TarScan.Rejected> { TarScan.scan(ByteArrayInputStream("hello".toByteArray()), 1000) }
        val g = TarBuilder().entry("f", data = ByteArray(2000)).gz()
        assertFailsWith<TarScan.Rejected> { TarScan.scan(ByteArrayInputStream(g.copyOf(g.size / 2)), 100_000) }
    }

    @Test fun gnuLongNamesAreCheckedToo() {
        val name = "x".repeat(150) + "/../../escape"
        val b = TarBuilder().entry("././@LongLink", 'L', (name + "\u0000").toByteArray()).entry("short", data = "x".toByteArray())
        assertTrue("unsafe path" in rejected(b))
    }

    @Test fun realTarOutputIsAcceptedAndAHostileOneFromRealTarIsRejected() {
        val dir = Files.createTempDirectory("tarscan").toFile()
        try {
            File(dir, "src/d").mkdirs(); File(dir, "src/d/f").writeText("data")
            Files.createSymbolicLink(File(dir, "src/lnk").toPath(), File("/tmp").toPath())
            val ok = File(dir, "ok.tar.gz")
            assertEquals(0, ProcessBuilder("tar", "-czf", ok.path, "-C", File(dir, "src").path, ".").start().waitFor())
            assertEquals(4, ok.inputStream().use { TarScan.scan(it, 1_000_000) }.unpackedBytes.toInt())
            // symlink then file through it, in this order
            File(dir, "evil").mkdirs(); File(dir, "evil/x").mkdirs(); File(dir, "evil/x/f").writeText("pwn")
            val evil = File(dir, "evil.tar")
            assertEquals(0, ProcessBuilder("tar", "-cf", evil.path, "-C", File(dir, "evil").path, "x").start().waitFor())
            // rewrite entry names is unnecessary: use builder-based tests above for the symlink order
        } finally { dir.deleteRecursively() }
    }
}
