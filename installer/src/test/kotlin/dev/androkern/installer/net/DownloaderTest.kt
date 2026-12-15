package dev.androkern.installer.net

import com.sun.net.httpserver.HttpServer
import dev.androkern.installer.tempRoot
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloaderTest {
    private val body = ByteArray(1_000_000) { (it * 31 + it / 7).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }

    private var server: HttpServer? = null
    private val requests = AtomicInteger()
    private val ranges = java.util.Collections.synchronizedList(mutableListOf<String?>())
    private val bytesSent = AtomicInteger()

    /** behavior knobs */
    @Volatile var honorRange = true
    @Volatile var dropFirstAfter = -1       // abort the first response body after this many bytes
    @Volatile var failStatuses = mutableListOf<Int>()  // statuses to return before succeeding

    private fun start(): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/f") { ex ->
            val n = requests.incrementAndGet()
            val range = ex.requestHeaders.getFirst("Range"); ranges += range
            synchronized(failStatuses) { if (failStatuses.isNotEmpty()) { val st = failStatuses.removeAt(0); ex.sendResponseHeaders(st, -1); ex.close(); return@createContext } }
            var start = 0
            if (honorRange && range != null) start = Regex("""bytes=(\d+)-""").find(range)!!.groupValues[1].toInt()
            if (start >= body.size) { ex.sendResponseHeaders(416, -1); ex.close(); return@createContext }
            val len = body.size - start
            if (start > 0) { ex.responseHeaders.add("Content-Range", "bytes $start-${body.size - 1}/${body.size}"); ex.sendResponseHeaders(206, len.toLong()) }
            else ex.sendResponseHeaders(200, len.toLong())
            val out = ex.responseBody
            if (n == 1 && dropFirstAfter >= 0) {
                out.write(body, start, dropFirstAfter); out.flush(); bytesSent.addAndGet(dropFirstAfter)
                ex.close() // closes with fewer bytes than Content-Length: client sees a short body
            } else { out.write(body, start, len); bytesSent.addAndGet(len); out.close() }
        }
        s.start(); server = s
        return "http://127.0.0.1:${s.address.port}/f"
    }

    @AfterTest fun stop() { server?.stop(0) }

    private fun dl() = Downloader(sleep = {}, allowInsecureForTests = true)
    private fun dest() = File(tempRoot(), "out/file.bin")

    @Test fun downloadsAndVerifies() {
        val d = dest(); dl().download(start(), d, sha, body.size.toLong())
        assertEquals(sha, Downloader.sha256Of(d))
        assertFalse(File(d.path + ".part").exists())
    }

    @Test fun resumesAfterAConnectionDropWithARangeRequest() {
        dropFirstAfter = 400_000
        val d = dest(); dl().download(start(), d, sha, body.size.toLong())
        assertEquals(sha, Downloader.sha256Of(d))
        assertEquals(listOf(null, "bytes=400000-"), ranges.toList())
        assertEquals(body.size, bytesSent.get(), "no byte is downloaded twice")
    }

    @Test fun resumesFromAPartialFileLeftByAnEarlierRun() {
        val d = dest(); d.parentFile!!.mkdirs()
        File(d.path + ".part").writeBytes(body.copyOf(250_000))
        dl().download(start(), d, sha, body.size.toLong())
        assertEquals(listOf("bytes=250000-"), ranges.toList())
        assertEquals(sha, Downloader.sha256Of(d))
    }

    @Test fun aServerThatIgnoresRangeStillYieldsACorrectFile() {
        honorRange = false
        val d = dest(); d.parentFile!!.mkdirs()
        File(d.path + ".part").writeBytes(body.copyOf(250_000))
        dl().download(start(), d, sha, body.size.toLong())
        assertEquals(sha, Downloader.sha256Of(d))
    }

    @Test fun wrongChecksumFailsAndLeavesNoFinalFileOrPartial() {
        val d = dest()
        assertFailsWith<ChecksumMismatchException> { dl().download(start(), d, "0".repeat(64), body.size.toLong()) }
        assertFalse(d.exists()); assertFalse(File(d.path + ".part").exists())
    }

    @Test fun wrongSizeIsRejected() {
        val d = dest()
        assertFailsWith<DownloadException> { dl().download(start(), d, sha, body.size + 5L) }
        assertFalse(d.exists())
    }

    @Test fun alreadyDownloadedFileIsNotFetchedAgain() {
        val d = dest(); val u = start()
        dl().download(u, d, sha, body.size.toLong())
        val before = requests.get()
        dl().download(u, d, sha, body.size.toLong())
        assertEquals(before, requests.get())
    }

    @Test fun clientErrorsAreNotRetried() {
        failStatuses = mutableListOf(404, 404, 404)
        val e = assertFailsWith<DownloadException> { dl().download(start(), dest(), sha) }
        assertFalse(e.retryable); assertEquals(1, requests.get())
    }

    @Test fun serverErrorsAreRetriedThenSucceed() {
        failStatuses = mutableListOf(503, 500)
        val d = dest(); dl().download(start(), d, sha)
        assertEquals(3, requests.get()); assertEquals(sha, Downloader.sha256Of(d))
    }

    @Test fun givesUpAfterMaxAttempts() {
        failStatuses = MutableList(10) { 503 }
        assertFailsWith<DownloadException> { Downloader(sleep = {}, maxAttempts = 3, allowInsecureForTests = true).download(start(), dest(), sha) }
        assertEquals(3, requests.get())
    }

    @Test fun refusesPlainHttpByDefault() {
        assertFailsWith<DownloadException> { Downloader().download("http://example.org/x", dest(), sha) }
    }

    @Test fun cancellingKeepsThePartialFileForALaterResume() {
        val d = dest(); var calls = 0
        assertFailsWith<DownloadCancelledException> {
            dl().download(start(), d, sha, body.size.toLong(), cancelled = { ++calls > 3 })
        }
        assertFalse(d.exists())
        assertTrue(File(d.path + ".part").length() in 1 until body.size.toLong())
    }
}
