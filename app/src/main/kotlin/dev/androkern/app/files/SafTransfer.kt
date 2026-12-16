package dev.androkern.app.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.app.terminal.TerminalSessions
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.files.FileScanner
import dev.androkern.installer.files.FileSink
import dev.androkern.installer.files.FileSource
import dev.androkern.installer.files.SafePath
import dev.androkern.installer.files.SourceEntry
import dev.androkern.installer.files.TransferEngine
import dev.androkern.installer.files.TransferPlan
import dev.androkern.installer.files.TransferPlanner
import dev.androkern.installer.files.TransferSink
import dev.androkern.installer.files.TransferSource
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Reads a document tree chosen with ACTION_OPEN_DOCUMENT_TREE into plain [SourceEntry]s plus a way to open each file. */
class SafTree(private val resolver: ContentResolver, private val tree: Uri) : TransferSource {
    private val uris = HashMap<String, Uri>()
    var rootName: String = "folder"; private set

    private fun children(parentDocId: String): List<Triple<String, String, Pair<String, Long>>> {
        val out = ArrayList<Triple<String, String, Pair<String, Long>>>()
        val q = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
        resolver.query(q, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
            while (c.moveToNext()) out += Triple(c.getString(0), c.getString(1) ?: "", (c.getString(2) ?: "") to (if (c.isNull(3)) 0L else c.getLong(3)))
        }
        return out
    }

    fun scan(): List<SourceEntry> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) rootName = it.getString(0) ?: "folder" }
        val out = ArrayList<SourceEntry>()
        fun walk(docId: String, prefix: String, depth: Int) {
            if (out.size > TransferPlanner.MAX_ENTRIES) return
            val taken = HashSet<String>()
            for ((id, rawName, ms) in children(docId)) {
                val name = SafePath.sanitizeName(rawName) ?: continue
                val unique = SafePath.uniqueName(name, taken); taken += unique
                val rel = if (prefix.isEmpty()) unique else "$prefix/$unique"
                val isDir = ms.first == DocumentsContract.Document.MIME_TYPE_DIR
                out += SourceEntry(rel, isDir, ms.second)
                uris[rel] = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                if (isDir && depth < SafePath.MAX_DEPTH) walk(id, rel, depth + 1)
            }
        }
        walk(rootId, "", 1)
        return out
    }

    /** Existing names directly in the tree root (for export collision checks). */
    fun rootNames(): Set<String> = children(DocumentsContract.getTreeDocumentId(tree)).map { it.second }.toSet()
    fun rootUri(): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun open(rel: String): InputStream = resolver.openInputStream(uris[rel] ?: throw IOException("unknown source")) ?: throw IOException("cannot open")
}

/** Source and size of one picked document (ACTION_OPEN_DOCUMENT). */
class SafFile(private val resolver: ContentResolver, val uri: Uri) : TransferSource {
    var name = "file"; var size = 0L
    init {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) { name = c.getString(0) ?: "file"; size = if (c.isNull(1)) 0 else c.getLong(1) }
        }
    }
    override fun open(rel: String): InputStream = resolver.openInputStream(uri) ?: throw IOException("cannot open")
}

/** Writes into a document tree (export of a folder). Providers may rename on collision; the plan already avoids collisions. */
class SafTreeSink(private val resolver: ContentResolver, private val root: Uri) : TransferSink {
    private val dirs = HashMap<String, Uri>().apply { put("", root) }
    private val files = HashMap<String, Uri>()
    private fun parent(rel: String) = dirs[rel.substringBeforeLast('/', "")] ?: throw IOException("missing folder")
    override fun mkdir(rel: String) {
        dirs[rel] = DocumentsContract.createDocument(resolver, parent(rel), DocumentsContract.Document.MIME_TYPE_DIR, rel.substringAfterLast('/')) ?: throw IOException("cannot create folder")
    }
    override fun write(rel: String, input: InputStream, maxBytes: Long, onBytes: (Long) -> Unit) {
        val name = rel.substringAfterLast('/')
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        val doc = DocumentsContract.createDocument(resolver, parent(rel), mime, name) ?: throw IOException("cannot create file")
        files[rel] = doc
        resolver.openOutputStream(doc, "w")?.use { out ->
            val buf = ByteArray(64 * 1024); var total = 0L
            while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > maxBytes) throw IOException("larger than announced"); out.write(buf, 0, n); onBytes(total) }
        } ?: throw IOException("cannot open for writing")
    }
    override fun discard(rel: String) { files[rel]?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } } }
}

/** Writes one file into the document the user created with ACTION_CREATE_DOCUMENT. */
class SafDocSink(private val resolver: ContentResolver, private val doc: Uri) : TransferSink {
    override fun mkdir(rel: String) {}
    override fun write(rel: String, input: InputStream, maxBytes: Long, onBytes: (Long) -> Unit) {
        resolver.openOutputStream(doc, "wt")?.use { out ->
            val buf = ByteArray(64 * 1024); var total = 0L
            while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > maxBytes) throw IOException("larger than announced"); out.write(buf, 0, n); onBytes(total) }
        } ?: throw IOException("cannot open for writing")
    }
    override fun discard(rel: String) { runCatching { DocumentsContract.deleteDocument(resolver, doc) } }
}

sealed interface XferState {
    data object Idle : XferState
    data class Running(val label: String, val fraction: Float?, val detail: String) : XferState
    data class Done(val message: String) : XferState
    data class Failed(val message: String) : XferState
}

/**
 * Import and export on a worker thread, with progress. The plan is built first (and shown as an error before any byte is
 * copied if space or safety rules fail). Messages contain counts and sizes only, never file names.
 */
class TransferController(context: Context, private val layout: Layout) {
    private val app = context.applicationContext
    private val journal = Journal(File(layout.state, "journal.log"))
    var state: XferState by mutableStateOf(XferState.Idle); private set
    @Volatile private var cancelFlag = false

    fun importDir(): File? = TerminalSessions.account(layout)?.let { File(File(layout.home, it.user), IMPORT_DIR) }
    fun homeDir(): File? = TerminalSessions.account(layout)?.let { File(layout.home, it.user) }

    private fun launch(label: String, op: String, work: () -> String) {
        if (state is XferState.Running) return
        cancelFlag = false
        state = XferState.Running(label, null, "")
        Thread({
            val id = "$op-${System.currentTimeMillis()}"
            journal.begin(id, op)
            try { val m = work(); journal.commit(id); state = XferState.Done(m) }
            catch (e: Throwable) { journal.abort(id, e.javaClass.simpleName); state = XferState.Failed(e.message ?: "Something went wrong.") }
        }, "androkern-transfer").start()
    }

    private fun mb(b: Long) = if (b < 1_000_000) "${(b + 999) / 1000} KB" else "${b / 1_000_000} MB"

    private fun run(plan: TransferPlan, src: TransferSource, sink: TransferSink, label: String, verb: String): String {
        if (!plan.ok) throw IOException(plan.error)
        val r = TransferEngine.run(plan, src, sink, { cancelFlag }) { p ->
            state = XferState.Running(label, if (p.totalBytes > 0) (p.doneBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) else null, "${p.doneFiles} of ${p.totalFiles} files, ${mb(p.doneBytes)}")
        }
        val skipped = if (plan.skipped.isEmpty()) "" else "\n" + TransferPlanner.describeSkipped(plan.skipped) + "."
        if (r.cancelled) return "Cancelled after ${r.copiedFiles} files.$skipped"
        if (r.failedFiles > 0) throw IOException("$verb ${r.copiedFiles} files; ${r.failedFiles} could not be copied.$skipped")
        return "$verb ${r.copiedFiles} files (${mb(r.bytes)}).$skipped"
    }

    fun importFiles(uris: List<Uri>) = launch("Importing…", "import") {
        val dir = importDir() ?: throw IOException("Linux is not installed yet.")
        dir.mkdirs()
        var n = 0; var bytes = 0L
        for (u in uris) {
            val f = SafFile(app.contentResolver, u)
            val plan = TransferPlanner.plan(listOf(SourceEntry("", false, f.size)), f.name, dir.list().orEmpty().toSet(), layout.root.usableSpace, singleFile = true)
            run(plan, f, FileSink(dir), "Importing…", "Imported"); n++; bytes += f.size
        }
        "Imported $n files (${mb(bytes)}) into ~/$IMPORT_DIR."
    }

    fun importFolder(tree: Uri) = launch("Importing…", "import") {
        val dir = importDir() ?: throw IOException("Linux is not installed yet.")
        dir.mkdirs()
        val t = SafTree(app.contentResolver, tree)
        val entries = t.scan()
        val plan = TransferPlanner.plan(entries, t.rootName, dir.list().orEmpty().toSet(), layout.root.usableSpace)
        run(plan, t, FileSink(dir), "Importing…", "Imported") + "\nIn ~/$IMPORT_DIR."
    }

    /** Copies a file of the guest home into the document the user created. */
    fun exportFile(source: File, dest: Uri) = launch("Exporting…", "export") {
        val home = homeDir() ?: throw IOException("Linux is not installed yet.")
        val rel = source.relativeTo(home).path
        val f = SafePath.resolveInside(home, rel) ?: throw IOException("That file is not in your home folder.")
        val plan = TransferPlanner.plan(FileScanner.single(f), f.name, emptySet(), null, singleFile = true)
        run(plan, FileSource(f), SafDocSink(app.contentResolver, dest), "Exporting…", "Exported")
    }

    /** Copies a folder of the guest home into a folder the user chose. Symbolic links are skipped, never followed. */
    fun exportFolder(source: File, tree: Uri) = launch("Exporting…", "export") {
        val home = homeDir() ?: throw IOException("Linux is not installed yet.")
        val dir = SafePath.resolveInside(home, source.relativeTo(home).path) ?: throw IOException("That folder is not in your home folder.")
        val t = SafTree(app.contentResolver, tree)
        val plan = TransferPlanner.plan(FileScanner.scan(dir), dir.name, t.rootNames(), null)
        run(plan, FileSource(dir), SafTreeSink(app.contentResolver, t.rootUri()), "Exporting…", "Exported")
    }

    fun cancel() { cancelFlag = true }
    fun dismiss() { if (state !is XferState.Running) state = XferState.Idle }

    companion object { const val IMPORT_DIR = "Import" }
}
