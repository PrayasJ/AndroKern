package dev.androkern.installer.net

import dev.androkern.installer.AtomicFile
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

open class DownloadException(message: String, val retryable: Boolean, cause: Throwable? = null) : IOException(message, cause)
class ChecksumMismatchException(val expected: String, val actual: String) :
    DownloadException("sha256 mismatch: expected $expected, got $actual", retryable = false)
class DownloadCancelledException : DownloadException("download cancelled", retryable = false)
/** The disk filled up while writing: retrying cannot help, so this is not retried and the message says what to do. */
class DiskFullException(cause: Throwable? = null) :
    DownloadException("Not enough free storage to finish the download. Free some space and try again; the part already downloaded is kept.", retryable = false, cause = cause)

/**
 * Resumable, checksum-verified HTTPS download.
 *
 * - Data goes to `<dest>.part`; a partial file survives crashes and is resumed with an HTTP Range request.
 * - A server that ignores Range (answers 200) makes the download restart from zero, never corrupt the file.
 * - The finished file is verified (sha256, and size if known) BEFORE it is moved to [dest] atomically;
 *   a mismatch deletes the partial file and fails, so a bad file never appears under its final name.
 * - Transient failures (I/O errors, 5xx, 429) are retried with backoff; 4xx are not.
 */
open class Downloader(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val maxAttempts: Int = 5,
    private val allowInsecureForTests: Boolean = false,
) {
    open fun download(
        url: String, dest: File, sha256: String, size: Long? = null,
        progress: (done: Long, total: Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ) {
        if (!allowInsecureForTests && !url.startsWith("https://")) throw DownloadException("refusing non-https URL", retryable = false)
        if (dest.isFile && sha256Of(dest) == sha256) { progress(dest.length(), dest.length()); return }
        dest.absoluteFile.parentFile!!.mkdirs()
        val part = File(dest.path + ".part")

        var attempt = 0
        var freshRetryUsed = false
        var resumedFromPart = false
        while (true) {
            if (cancelled()) throw DownloadCancelledException()
            attempt++
            try {
                resumedFromPart = fetchOnce(url, part, size, progress, cancelled) > 0
                finish(part, dest, sha256, size)
                return
            } catch (e: ChecksumMismatchException) {
                part.delete()
                // A partial file left by an earlier run can be damaged (power loss leaves zero-filled blocks in data that was
                // never synced). Do not fail the install for that: throw it away and fetch once from the start.
                if (resumedFromPart && !freshRetryUsed) { freshRetryUsed = true; continue }
                throw e
            } catch (e: DownloadException) {
                if (!e.retryable || attempt >= maxAttempts) throw e
                sleep(backoffMs(attempt))
            } catch (e: IOException) {
                if (isDiskFull(e)) throw DiskFullException(e)
                if (attempt >= maxAttempts) throw DownloadException("download failed after $attempt attempts: ${e.message}", retryable = false, cause = e)
                sleep(backoffMs(attempt))
            }
        }
    }

    private fun backoffMs(attempt: Int) = minOf(30_000L, 500L shl (attempt - 1))

    /** Returns the byte offset the data was appended from (0 = a fresh download, more = resumed from a partial file). */
    private fun fetchOnce(url: String, part: File, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean): Long {
        var offset = if (part.isFile) part.length() else 0L
        var startedAt = 0L
        if (size != null && offset > size) { part.delete(); offset = 0 }
        if (size != null && offset == size) return offset // already complete, verify in finish()

        val c = open(URL(url))
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "AndroKern")
            c.setRequestProperty("Accept-Encoding", "identity") // exact bytes, so Range offsets and hashes are meaningful
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            val code = c.responseCode
            // A redirect must not leave HTTPS (HttpURLConnection already refuses https -> http; this keeps it that way).
            if (!allowInsecureForTests && c.url.protocol != "https") throw DownloadException("refusing a redirect to a non-https URL", retryable = false)
            when {
                code == 206 -> {
                    val start = Regex("""bytes (\d+)-""").find(c.getHeaderField("Content-Range") ?: "")?.groupValues?.get(1)?.toLongOrNull()
                    if (start != offset) throw DownloadException("server resumed at $start, expected $offset", retryable = true).also { part.delete() }
                }
                code == 200 -> offset = 0 // Range ignored: start over
                code == 416 -> { part.delete(); throw DownloadException("range not satisfiable, restarting", retryable = true) }
                code == 429 || code >= 500 -> throw DownloadException("HTTP $code", retryable = true)
                else -> throw DownloadException("HTTP $code for $url", retryable = false)
            }
            startedAt = offset
            val remaining = c.contentLengthLong
            val total = size ?: if (remaining >= 0) offset + remaining else -1L
            RandomAccessFile(part, "rw").use { out ->
                out.setLength(offset)
                out.seek(offset)
                var done = offset
                val buf = ByteArray(64 * 1024)
                c.inputStream.use { input ->
                    while (true) {
                        if (cancelled()) throw DownloadCancelledException()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        progress(done, total)
                    }
                }
                if (remaining >= 0 && done != offset + remaining) throw DownloadException("short body: got ${done - offset} of $remaining bytes", retryable = true)
            }
            return startedAt
        } finally {
            c.disconnect()
        }
    }

    private fun finish(part: File, dest: File, sha256: String, size: Long?) {
        if (size != null && part.length() != size) {
            val got = part.length(); part.delete()
            throw DownloadException("size mismatch: expected $size, got $got", retryable = false)
        }
        val actual = sha256Of(part)
        if (actual != sha256) throw ChecksumMismatchException(sha256, actual)
        Files.move(part.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        AtomicFile.syncDir(dest.absoluteFile.parentFile!!)
    }

    companion object {
        /** True for the I/O error the kernel reports when the volume is full (ENOSPC) or the quota is used up (EDQUOT). */
        fun isDiskFull(e: IOException): Boolean {
            val m = e.message ?: return false
            return m.contains("No space left", ignoreCase = true) || m.contains("ENOSPC") || m.contains("Disk quota exceeded", ignoreCase = true)
        }

        fun sha256Of(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
