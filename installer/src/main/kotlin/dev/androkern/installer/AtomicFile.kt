package dev.androkern.installer

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Crash-safe file replacement: write to a temp file in the same directory, fsync it, rename it over
 * the target, then fsync the directory. A reader (or a restart after kill -9 or power loss) sees either the
 * complete old content or the complete new content, never a partial file.
 */
object AtomicFile {
    fun write(target: File, bytes: ByteArray) {
        val dir = target.absoluteFile.parentFile ?: error("no parent for $target")
        dir.mkdirs()
        val tmp = File(dir, ".${target.name}.tmp-${java.util.UUID.randomUUID()}")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                throw java.io.IOException("atomic rename not supported for $target", e)
            }
            syncDir(dir)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Streams [input] into [target] with the same crash-safety as [write]: temp file in the same directory, fsync,
     * atomic rename, directory fsync. Never overwrites silently when [replace] is false (fails if [target] exists).
     * [onBytes] is called with the running total; throwing from it (cancel) removes the temp file. Returns bytes copied.
     * [maxBytes] aborts when the source turns out larger than announced (providers lie about sizes).
     */
    fun copyFrom(target: File, input: java.io.InputStream, replace: Boolean = false, maxBytes: Long = Long.MAX_VALUE, onBytes: (Long) -> Unit = {}): Long {
        val dir = target.absoluteFile.parentFile ?: error("no parent for $target")
        dir.mkdirs()
        if (!replace && java.nio.file.Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw java.io.IOException("destination exists")
        val tmp = File(dir, ".${target.name.take(100)}.tmp-${java.util.UUID.randomUUID()}")
        try {
            var total = 0L
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw java.io.IOException("source is larger than announced")
                    out.write(buf, 0, n)
                    onBytes(total)
                }
                out.flush()
                out.fd.sync()
            }
            if (replace) Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            else {
                // ATOMIC_MOVE refuses to overwrite on some filesystems and silently replaces on others: check, then move.
                if (java.nio.file.Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw java.io.IOException("destination exists")
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            syncDir(dir)
            return total
        } finally {
            tmp.delete()
        }
    }

    fun writeText(target: File, text: String) = write(target, text.toByteArray(Charsets.UTF_8))

    fun readTextOrNull(file: File): String? = if (file.isFile) file.readText(Charsets.UTF_8) else null

    /** Best effort: some filesystems refuse to open a directory for fsync. */
    fun syncDir(dir: File) {
        try {
            java.nio.channels.FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: Exception) {
        }
    }

    /** Removes leftover temp files from interrupted writes in [dir]. */
    fun cleanupTemps(dir: File): Int {
        var n = 0
        dir.listFiles()?.forEach { if (it.isFile && it.name.startsWith(".") && it.name.contains(".tmp-")) { if (it.delete()) n++ } }
        return n
    }
}
