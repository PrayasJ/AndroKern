package dev.androkern.installer.files

import dev.androkern.installer.AtomicFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption

/** Where bytes come from: a SAF tree on import, the guest home on export. [rel] is a [PlanItem.srcRel]. */
interface TransferSource { fun open(rel: String): InputStream }

/** Where bytes go. [rel] is a [PlanItem.destRel], relative to the destination root. Must never overwrite. */
interface TransferSink {
    fun mkdir(rel: String)
    fun write(rel: String, input: InputStream, maxBytes: Long, onBytes: (Long) -> Unit)
    /** Best-effort removal of a partly written item after a failure. */
    fun discard(rel: String) {}
}

data class TransferProgress(val doneBytes: Long, val totalBytes: Long, val doneFiles: Int, val totalFiles: Int)

class TransferResult(val copiedFiles: Int, val failedFiles: Int, val bytes: Long, val cancelled: Boolean)

class CancelledException : IOException("cancelled")

/**
 * Runs a [TransferPlan]. Failures of single files are counted, not logged by name (no file names in logs or
 * messages), and do not stop the others; cancelling stops at the next chunk and discards the half-written file.
 */
object TransferEngine {
    fun run(plan: TransferPlan, source: TransferSource, sink: TransferSink, cancelled: () -> Boolean = { false }, onProgress: (TransferProgress) -> Unit = {}): TransferResult {
        require(plan.ok) { "plan has an error" }
        val totalFiles = plan.fileCount
        var doneFiles = 0; var failed = 0; var done = 0L
        var lastReport = 0L
        fun report(force: Boolean = false) {
            val now = System.nanoTime()
            if (force || now - lastReport > 100_000_000L) { lastReport = now; onProgress(TransferProgress(done, plan.totalBytes, doneFiles, totalFiles)) }
        }
        for (item in plan.items) {
            if (cancelled()) return TransferResult(doneFiles, failed, done, true)
            if (item.isDir) {
                try { sink.mkdir(item.destRel) } catch (_: IOException) { failed++ }
                continue
            }
            val before = done
            try {
                source.open(item.srcRel).use { input ->
                    sink.write(item.destRel, input, maxOf(item.size, 0) + 1024 * 1024) { n ->
                        if (cancelled()) throw CancelledException()
                        done = before + n; report()
                    }
                }
                doneFiles++
            } catch (_: CancelledException) {
                sink.discard(item.destRel); done = before
                return TransferResult(doneFiles, failed, done, true)
            } catch (_: Exception) {
                sink.discard(item.destRel); failed++; done = before + item.size
            }
            report()
        }
        report(force = true)
        return TransferResult(doneFiles, failed, done, false)
    }
}

/** Sink into a local directory (import into the guest home or shared folder). Never overwrites, never leaves the root. */
class FileSink(private val root: File) : TransferSink {
    private fun target(rel: String): File = SafePath.resolveInside(root, rel) ?: throw IOException("unsafe destination")
    override fun mkdir(rel: String) { val d = target(rel); if (!d.isDirectory && !d.mkdirs()) throw IOException("cannot create folder") }
    override fun write(rel: String, input: InputStream, maxBytes: Long, onBytes: (Long) -> Unit) {
        AtomicFile.copyFrom(target(rel), input, replace = false, maxBytes = maxBytes, onBytes = onBytes)
    }
}

/** Source from a local directory (export from the guest home). Refuses symlinks, so nothing outside the chosen tree is ever read. */
class FileSource(private val root: File) : TransferSource {
    override fun open(rel: String): InputStream {
        val f = if (rel.isEmpty()) root else SafePath.resolveInside(root, rel) ?: throw IOException("unsafe source")
        if (Files.isSymbolicLink(f.toPath())) throw IOException("symbolic link")
        return f.inputStream()
    }
}

/** Lists a local tree without following symlinks (they are reported as such, so the planner skips them). */
object FileScanner {
    fun scan(root: File, limit: Int = TransferPlanner.MAX_ENTRIES + 1): List<SourceEntry> {
        val out = ArrayList<SourceEntry>()
        fun walk(dir: File, prefix: String, depth: Int) {
            if (out.size > limit) return
            val kids = dir.listFiles() ?: return
            for (k in kids.sortedBy { it.name }) {
                if (out.size > limit) return
                val rel = if (prefix.isEmpty()) k.name else "$prefix/${k.name}"
                if (k.name.contains(".tmp-")) continue
                if (Files.isSymbolicLink(k.toPath())) { out += SourceEntry(rel, false, 0, true); continue }
                if (k.isDirectory) { out += SourceEntry(rel, true, 0); if (depth < SafePath.MAX_DEPTH) walk(k, rel, depth + 1) else out += SourceEntry("$rel/" + "x/".repeat(SafePath.MAX_DEPTH + 1), false, 0) }
                else if (k.isFile) out += SourceEntry(rel, false, k.length())
            }
        }
        if (Files.isSymbolicLink(root.toPath())) return emptyList()
        walk(root, "", 1)
        return out
    }

    /** Entry for a single file chosen for export. */
    fun single(file: File): List<SourceEntry> =
        if (Files.isSymbolicLink(file.toPath()) || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) emptyList() else listOf(SourceEntry("", false, file.length()))
}
