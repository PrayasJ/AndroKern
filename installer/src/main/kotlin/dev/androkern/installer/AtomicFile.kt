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
