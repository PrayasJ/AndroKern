package dev.androkern.installer

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

class BackupException(message: String) : Exception(message)

class BackupResult(val bytes: Long, val sha256: String)

/**
 * Backup and restore of the user's `home/` as a tar.gz.
 *
 * Backup streams `tar -czf -` into the caller's stream (a document the user picked) and returns its SHA-256 so the
 * user can record it. Restore never trusts the archive: it is copied aside, its listing is checked (no absolute paths,
 * no `..`), gzip's own CRC is verified by a full read, it is extracted into a staging directory, and only then swapped
 * in. The previous `home/` is renamed to `home.before-restore`, never deleted, so a wrong restore can be undone.
 */
class HomeBackup(private val layout: Layout, private val journal: Journal, private val tar: String = "/system/bin/tar") {
    val previousHome: File get() = File(layout.root, "home.before-restore")
    private val staging get() = File(layout.root, "home.restoring")
    private val incoming get() = File(layout.tmp, "restore-incoming.tar.gz")

    fun create(out: OutputStream): BackupResult {
        val op = "backup-${System.currentTimeMillis()}"
        journal.begin(op, "backup home")
        try {
            val p = ProcessBuilder(tar, "-czf", "-", "-C", layout.home.absolutePath, ".").redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
            val md = MessageDigest.getInstance("SHA-256")
            var n = 0L
            DigestOutputStream(out, md).use { o -> p.inputStream.use { i -> n = i.copyTo(o) } }
            val code = p.waitFor()
            if (code != 0) throw BackupException("tar exited $code while creating the backup")
            journal.commit(op)
            return BackupResult(n, md.digest().joinToString("") { "%02x".format(it) })
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName); throw e
        }
    }

    /** [expectedSha256], when the user has the checksum shown at backup time, is verified BEFORE anything is extracted or swapped. */
    fun restore(input: InputStream, sizeHint: Long? = null, expectedSha256: String? = null) {
        val op = "restore-${System.currentTimeMillis()}"
        journal.begin(op, "restore home")
        try {
            layout.tmp.mkdirs()
            incoming.delete()
            val md = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(incoming.outputStream(), md).use { input.copyTo(it) }
            if (expectedSha256 != null && md.digest().joinToString("") { "%02x".format(it) } != expectedSha256.trim().lowercase())
                throw BackupException("The backup does not match the checksum you entered; it was not restored.")
            val free = layout.root.usableSpace
            if (free < incoming.length() * 3) throw BackupException("Not enough free space to restore (need about ${incoming.length() * 3 / 1_000_000} MB).")

            journal.step(op, "verify")
            // Our own reader first: symlink escapes, device nodes and gzip bombs are refused before any file is written.
            try {
                incoming.inputStream().use { TarScan.scan(it, maxUnpackedBytes = (free - incoming.length()).coerceAtLeast(0) * 9 / 10) }
            } catch (e: TarScan.Rejected) {
                throw BackupException("The backup was rejected: ${e.message}")
            }
            val listing = run(listOf(tar, "-tzf", incoming.absolutePath))
            if (listing.first != 0) throw BackupException("This is not a readable AndroKern backup (corrupt or not a tar.gz).")
            for (line in listing.second.lineSequence().filter { it.isNotBlank() }) {
                val parts = line.split('/')
                if (line.startsWith("/") || parts.any { it == ".." }) throw BackupException("The backup contains an unsafe path and was rejected: $line")
            }

            journal.step(op, "extract")
            staging.deleteRecursively(); staging.mkdirs()
            val x = run(listOf(tar, "-xzf", incoming.absolutePath, "-C", staging.absolutePath))
            if (x.first != 0) { staging.deleteRecursively(); throw BackupException("Extraction failed (the backup may be truncated).") }

            journal.step(op, "swap")
            previousHome.deleteRecursively()
            if (layout.home.exists() && !layout.home.renameTo(previousHome)) throw BackupException("Could not move the current home aside.")
            if (!staging.renameTo(layout.home)) {
                previousHome.renameTo(layout.home) // put it back
                throw BackupException("Could not put the restored home in place; your current home was kept.")
            }
            incoming.delete()
            journal.commit(op)
        } catch (e: Throwable) {
            incoming.delete()
            journal.abort(op, e.message ?: e.javaClass.simpleName); throw e
        }
    }

    fun deletePreviousHome() { previousHome.deleteRecursively() }

    private fun run(argv: List<String>): Pair<Int, String> {
        val p = ProcessBuilder(argv).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }
}
