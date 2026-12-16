package dev.androkern.app.setup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.installer.HomeBackup
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import java.io.File

/** What the saved/restored screen shows. [sha256] is null for a restore. */
class BackupSummary(val fileName: String, val bytes: Long, val sha256: String?)

/** Runs backup and restore of `home/` on a worker thread; the document is whatever the user picked in the system file picker. */
class BackupController(context: Context, private val layout: Layout) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val engine = HomeBackup(layout, Journal(File(layout.state, "journal.log")))

    var phase: InstallPhase by mutableStateOf(InstallPhase.Idle); private set
    var message by mutableStateOf(""); private set
    var previousHomeMb by mutableStateOf(previousSizeMb()); private set
    /** True while (or after) a restore, false for a backup; decides the wording of every screen. */
    var restoring by mutableStateOf(false); private set
    var doneBytes by mutableLongStateOf(0); private set
    /** Size of the file being restored, 0 when unknown (a backup has no known total: the archive is compressed on the fly). */
    var totalBytes by mutableLongStateOf(0); private set
    var fileName by mutableStateOf(""); private set
    var summary: BackupSummary? by mutableStateOf(null); private set
    var lastBackupMs by mutableLongStateOf(prefs.getLong("last_backup_ms", 0)); private set
    val canCancel: Boolean get() = phase is InstallPhase.Running && !restoring

    @Volatile private var cancelled = false
    private var lastUri: Uri? = null

    private fun previousSizeMb(): Long = if (engine.previousHome.exists()) engine.previousHome.walkTopDown().sumOf { it.length() } / 1_000_000 else -1

    private fun query(uri: Uri, column: String): Any? = runCatching {
        app.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
            if (!c.moveToFirst()) null else if (column == OpenableColumns.SIZE) c.getLong(0) else c.getString(0)
        }
    }.getOrNull()

    private fun launch(label: String, isRestore: Boolean, uri: Uri, work: () -> BackupSummary) {
        if (phase is InstallPhase.Running) return
        cancelled = false; lastUri = uri
        restoring = isRestore; summary = null; doneBytes = 0; totalBytes = 0
        fileName = (query(uri, OpenableColumns.DISPLAY_NAME) as? String) ?: ""
        message = label; phase = InstallPhase.Running
        Thread({
            try {
                val s = work()
                summary = s; message = ""; phase = InstallPhase.Done
                if (!isRestore) { lastBackupMs = System.currentTimeMillis(); prefs.edit().putLong("last_backup_ms", lastBackupMs).apply() }
            } catch (e: Throwable) {
                if (!isRestore) runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }   // never leave a half-written file that looks like a backup
                if (cancelled || e is BackupCancelled) phase = InstallPhase.Idle
                else phase = InstallPhase.Failed(e.message ?: e.javaClass.simpleName)
            } finally { previousHomeMb = previousSizeMb() }
        }, "androkern-backup").start()
    }

    fun backupTo(uri: Uri) = launch("Backing up…", false, uri) {
        val raw = app.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("Could not open the file to write.")
        val r = engine.create(CountingOut(raw, { doneBytes = it }, { cancelled }))
        BackupSummary(fileName, r.bytes, r.sha256)
    }

    fun restoreFrom(uri: Uri) = launch("Restoring…", true, uri) {
        totalBytes = (query(uri, OpenableColumns.SIZE) as? Long) ?: 0
        val raw = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open the backup.")
        CountingIn(raw, { doneBytes = it }, { cancelled }).use { engine.restore(it, totalBytes.takeIf { t -> t > 0 }) }
        BackupSummary(fileName, totalBytes, null)
    }

    /** Stops a running backup (the half-written file is deleted). A restore is not cancellable: it is a short, journaled swap once the copy is done. */
    fun cancel() { if (canCancel) cancelled = true }

    /** Same file again after a failure. */
    fun retry() { val u = lastUri ?: return; if (phase is InstallPhase.Failed) { phase = InstallPhase.Idle; if (restoring) restoreFrom(u) else backupTo(u) } }

    fun deletePreviousHome() { engine.deletePreviousHome(); previousHomeMb = previousSizeMb() }
    fun dismiss() { if (phase !is InstallPhase.Running) phase = InstallPhase.Idle }
}
