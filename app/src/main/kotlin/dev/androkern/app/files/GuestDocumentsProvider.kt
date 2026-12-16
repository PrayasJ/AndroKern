package dev.androkern.app.files

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import dev.androkern.app.terminal.TerminalSessions
import dev.androkern.installer.Layout
import dev.androkern.installer.files.DocPaths
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

/**
 * Shows the guest's home and the shared folder in Android's Files app and in every app's document picker.
 *
 * Security design: the provider is exported but protected by `android.permission.MANAGE_DOCUMENTS`, which only the
 * system's document UI holds, so other apps cannot call it directly; they get access to a document the user picked
 * through a one-document or one-folder URI grant. All path decisions are in [DocPaths] (unit tested): two fixed roots
 * (the home of the guest user, and the shared folder), traversal and symlinks leaving a root are refused, and keys
 * and credentials at the top of the home (`.ssh`, `.gnupg`, ...) are never visible. Nothing else of the app's
 * private storage (rootfs, state, other users' homes) is reachable.
 */
class GuestDocumentsProvider : DocumentsProvider() {
    private val layout: Layout get() = Layout(context!!.filesDir)

    private fun homeDir(): File? = TerminalSessions.account(layout)?.let { File(layout.home, it.user) }.takeIf { it?.isDirectory == true }
    private fun sharedDir(): File? = FilesAccess.sharedDir(context!!)?.also { it.mkdirs() }?.takeIf { it.isDirectory }
    private fun rootDir(root: String): File? = if (root == DocPaths.ROOT_HOME) homeDir() else sharedDir()

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val flags = Root.FLAG_SUPPORTS_CREATE or Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD
        fun add(id: String, title: String, summary: String) = c.newRow()
            .add(Root.COLUMN_ROOT_ID, id).add(Root.COLUMN_DOCUMENT_ID, "$id:").add(Root.COLUMN_TITLE, title)
            .add(Root.COLUMN_SUMMARY, summary).add(Root.COLUMN_FLAGS, flags).add(Root.COLUMN_ICON, android.R.drawable.ic_menu_agenda)
            .add(Root.COLUMN_MIME_TYPES, "*/*")
        if (homeDir() != null) add(DocPaths.ROOT_HOME, "Linux home", "Your files in AndroKern")
        if (sharedDir() != null) add(DocPaths.ROOT_SHARED, "Shared with Linux", "Appears as ~/shared in Linux")
        return c
    }

    private data class Doc(val id: DocPaths.Id, val file: File)

    private fun doc(documentId: String?): Doc {
        val id = DocPaths.parse(documentId) ?: throw FileNotFoundException("invalid document")
        val root = rootDir(id.root) ?: throw FileNotFoundException("not available")
        val f = DocPaths.resolve(root, id) ?: throw FileNotFoundException("not found")
        return Doc(id, f)
    }

    private fun existing(documentId: String?): Doc = doc(documentId).also { if (!it.file.exists()) throw FileNotFoundException("not found") }

    private fun mime(f: File): String {
        if (f.isDirectory) return Document.MIME_TYPE_DIR
        val ext = f.name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun addRow(c: MatrixCursor, d: Doc) {
        val f = d.file
        var flags = 0
        if (f.isDirectory) { if (f.canWrite()) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE }
        else if (f.canWrite()) flags = flags or Document.FLAG_SUPPORTS_WRITE
        if (!d.id.isRoot) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, d.id.toString())
            .add(Document.COLUMN_DISPLAY_NAME, if (d.id.isRoot) (if (d.id.root == DocPaths.ROOT_HOME) "Linux home" else "Shared with Linux") else d.id.name)
            .add(Document.COLUMN_MIME_TYPE, mime(f)).add(Document.COLUMN_SIZE, if (f.isFile) f.length() else null)
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified()).add(Document.COLUMN_FLAGS, flags)
    }

    override fun queryDocument(documentId: String?, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DEFAULT_DOC_PROJECTION).also { addRow(it, existing(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String?, projection: Array<out String>?, sortOrder: String?): Cursor {
        val parent = existing(parentDocumentId)
        if (!parent.file.isDirectory) throw FileNotFoundException("not a folder")
        val c = MatrixCursor(projection ?: DEFAULT_DOC_PROJECTION)
        val root = rootDir(parent.id.root) ?: throw FileNotFoundException("not available")
        for (k in parent.file.listFiles().orEmpty().sortedBy { it.name.lowercase() }) {
            if (DocPaths.hidden(parent.id, k.name)) continue
            // A symlink that leaves the root is invisible, not an error.
            val child = parent.id.child(k.name)
            val resolved = DocPaths.resolve(root, child) ?: continue
            if (!resolved.exists()) continue
            addRow(c, Doc(child, resolved))
        }
        return c
    }

    override fun isChildDocument(parentDocumentId: String?, documentId: String?): Boolean {
        val p = DocPaths.parse(parentDocumentId) ?: return false
        val c = DocPaths.parse(documentId) ?: return false
        return DocPaths.isChild(p, c)
    }

    override fun openDocument(documentId: String?, mode: String?, signal: CancellationSignal?): ParcelFileDescriptor {
        val d = existing(documentId)
        if (!d.file.isFile) throw FileNotFoundException("not a file")
        val m = when (mode) { "r" -> ParcelFileDescriptor.MODE_READ_ONLY; "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
            "wa" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_APPEND; "rw" -> ParcelFileDescriptor.MODE_READ_WRITE
            "rwt" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE; else -> throw FileNotFoundException("bad mode") }
        return ParcelFileDescriptor.open(d.file, m)
    }

    override fun createDocument(parentDocumentId: String?, mimeType: String?, displayName: String?): String {
        val parent = existing(parentDocumentId)
        if (!parent.file.isDirectory) throw FileNotFoundException("not a folder")
        val taken = parent.file.list().orEmpty().toSet()
        val name = DocPaths.newChildName(displayName ?: "", taken, parent.id) ?: throw FileNotFoundException("bad name")
        val childId = parent.id.child(name)
        val target = DocPaths.resolve(rootDir(parent.id.root)!!, childId) ?: throw FileNotFoundException("bad name")
        if (Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw FileNotFoundException("exists")
        val ok = if (mimeType == Document.MIME_TYPE_DIR) target.mkdir() else target.createNewFile()
        if (!ok) throw FileNotFoundException("cannot create")
        return childId.toString()
    }

    override fun deleteDocument(documentId: String?) {
        val d = existing(documentId)
        if (d.id.isRoot) throw SecurityException("cannot delete a root")
        // Never follow links while deleting: a symlinked folder is unlinked, its target is left alone.
        if (!deleteTree(entry(d))) throw FileNotFoundException("cannot delete")
    }

    /** The directory entry itself (a symlink stays a symlink): the resolved parent plus the last name. */
    private fun entry(d: Doc): File {
        val parent = DocPaths.resolve(rootDir(d.id.root) ?: throw FileNotFoundException("not available"), DocPaths.Id(d.id.root, d.id.rel.substringBeforeLast('/', "")))
            ?: throw FileNotFoundException("not found")
        return File(parent, d.id.name)
    }

    private fun deleteTree(f: File): Boolean {
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach { deleteTree(it) }
        return f.delete()
    }

    override fun renameDocument(documentId: String?, displayName: String?): String {
        val d = existing(documentId)
        if (d.id.isRoot) throw SecurityException("cannot rename a root")
        val parentId = DocPaths.Id(d.id.root, d.id.rel.substringBeforeLast('/', ""))
        val src = entry(d)
        val taken = src.parentFile?.list().orEmpty().filter { it != src.name }.toSet()
        val name = DocPaths.newChildName(displayName ?: "", taken, parentId) ?: throw FileNotFoundException("bad name")
        val newId = parentId.child(name)
        val target = DocPaths.resolve(rootDir(d.id.root)!!, newId) ?: throw FileNotFoundException("bad name")
        if (!src.renameTo(target)) throw FileNotFoundException("cannot rename")
        return newId.toString()
    }

    companion object {
        private val DEFAULT_ROOT_PROJECTION = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_MIME_TYPES)
        private val DEFAULT_DOC_PROJECTION = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE)
        const val AUTHORITY = "dev.androkern.documents"
    }
}
