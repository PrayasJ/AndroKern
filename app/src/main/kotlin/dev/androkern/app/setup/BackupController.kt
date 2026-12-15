package dev.androkern.app.setup

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.installer.HomeBackup
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import java.io.File

/** Runs backup and restore of `home/` on a worker thread; the document is whatever the user picked in the system file picker. */
class BackupController(context: Context, private val layout: Layout) {
    private val app = context.applicationContext
    private val engine = HomeBackup(layout, Journal(File(layout.state, "journal.log")))

    var phase: InstallPhase by mutableStateOf(InstallPhase.Idle); private set
    var message by mutableStateOf(""); private set
    var previousHomeMb by mutableStateOf(previousSizeMb()); private set

    private fun previousSizeMb(): Long = if (engine.previousHome.exists()) engine.previousHome.walkTopDown().sumOf { it.length() } / 1_000_000 else -1

    private fun launch(label: String, work: () -> String) {
        if (phase is InstallPhase.Running) return
        phase = InstallPhase.Running; message = label
        Thread({
            try { message = work(); phase = InstallPhase.Done }
            catch (e: Throwable) { phase = InstallPhase.Failed(e.message ?: e.javaClass.simpleName) }
            finally { previousHomeMb = previousSizeMb() }
        }, "androkern-backup").start()
    }

    fun backupTo(uri: Uri) = launch("Backing up…") {
        val out = app.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("Could not open the file to write.")
        val r = out.use { engine.create(it) }
        "Backed up ${if (r.bytes < 1_000_000) "${(r.bytes + 999) / 1000} KB" else "${r.bytes / 1_000_000} MB"}.\nSHA-256: ${r.sha256}\nKeep this checksum to verify the file later."
    }

    fun restoreFrom(uri: Uri) = launch("Restoring…") {
        val input = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open the backup.")
        input.use { engine.restore(it) }
        "Restored. Your previous files were kept; delete them below once you are happy."
    }

    fun deletePreviousHome() { engine.deletePreviousHome(); previousHomeMb = previousSizeMb() }
    fun dismiss() { if (phase !is InstallPhase.Running) phase = InstallPhase.Idle }
}
