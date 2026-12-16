package dev.androkern.app.setup

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.FlowNotice
import dev.androkern.app.ui.KeyValueRow
import dev.androkern.app.ui.MonoBox
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.StatusHead
import dev.androkern.app.ui.WorkBar

/**
 * Backup and restore of the user's files (design boards PhoneBackupFlow, TabletBackupFlow, TabletBackups):
 * idle with the last backup, progress with a running checksum, saved, restore with a safety copy, and failure.
 * [onBackup]/[onRestore] open the system file picker (the Activity owns the launchers).
 */
@Composable
fun BackupCard(c: BackupController, sessionsOpen: Boolean, onBackup: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ak.colors
    var confirmRestore by remember { mutableStateOf(false) }
    AkCard(modifier.widthIn(max = 560.dp)) {
        Text(if (c.phase is InstallPhase.Idle) "Backups" else "Your files", style = MaterialTheme.typography.titleMedium)
        when (val p = c.phase) {
            InstallPhase.Running -> {
                Text(if (c.restoring) "Restoring your files" else "Backing up your files", style = MaterialTheme.typography.titleSmall)
                if (c.fileName.isNotEmpty()) Text("/home \u2192 ${c.fileName}", fontFamily = dev.androkern.app.ui.MonoFamily, style = MaterialTheme.typography.bodySmall, color = colors.muted)
                WorkBar(if (c.totalBytes > 0) (c.doneBytes.toFloat() / c.totalBytes).coerceIn(0f, 1f) else null)
                Text(BackupText.progress(c.doneBytes, c.totalBytes, c.restoring) + if (c.restoring) " \u00b7 your current files are kept aside" else " \u00b7 checksum on the fly",
                    fontFamily = dev.androkern.app.ui.MonoFamily, style = MaterialTheme.typography.bodySmall, color = colors.muted)
                if (c.canCancel) AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Outline)
            }
            is InstallPhase.Failed -> {
                val f = BackupText.failure(c.restoring, p.message)
                StatusHead(f.title, "Failed", PillKind.Bad)
                FlowNotice(f.body, error = true)
                if (c.restoring) {
                    AkButton("Choose another backup", { c.dismiss(); onRestore() }, Modifier.fillMaxWidth(), enabled = !sessionsOpen)
                } else {
                    AkButton("Choose another folder", { c.dismiss(); onBackup() }, Modifier.fillMaxWidth())
                    AkButton("Try again", c::retry, Modifier.fillMaxWidth(), BtnKind.Tonal)
                }
                AkButton("Close", c::dismiss, Modifier.fillMaxWidth(), BtnKind.Outline)
            }
            InstallPhase.Done -> {
                val s = c.summary
                if (s?.sha256 != null) {
                    StatusHead("Backup saved", "Saved")
                    Text(listOf(s.fileName, BackupText.size(s.bytes)).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), style = MaterialTheme.typography.bodyMedium)
                    MonoBox("sha256 ${s.sha256}")
                    Text("Short form ${BackupText.shortSha(s.sha256)}. Keep this checksum to verify the file later.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                } else {
                    StatusHead("Files restored", "Restored")
                    if (s != null && s.fileName.isNotEmpty()) {
                        KeyValueRow("Backup", s.fileName)
                        if (s.bytes > 0) KeyValueRow("Size", BackupText.size(s.bytes))
                        KeyValueRow("Checksum", "verified")
                    }
                    Text("Your previous files were kept; delete them below once you are happy.", style = MaterialTheme.typography.bodyMedium)
                }
                AkButton("Done", c::dismiss, Modifier.fillMaxWidth())
            }
            InstallPhase.Idle -> {
                val last = BackupText.lastBackup(System.currentTimeMillis(), c.lastBackupMs)
                Text(if (last != null) "Last backup $last" else "No backup yet", style = MaterialTheme.typography.titleSmall, color = if (last != null) colors.text else colors.amber)
                Text("Back up your home folder to a file you choose (a checksum is shown so you can verify it later), or restore one. " +
                    "Uninstalling the app or clearing its data deletes your files, so keep a backup somewhere safe.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                AkButton("Back up now", onBackup, Modifier.fillMaxWidth())
                AkButton("Restore from a backup", { confirmRestore = true }, Modifier.fillMaxWidth(), kind = BtnKind.Outline, enabled = !sessionsOpen)
                if (sessionsOpen) Text("Close your terminals first (restoring replaces your files).", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
        }
        if (c.previousHomeMb >= 0 && c.phase !is InstallPhase.Running) {
            FlowNotice("Your files from before the last restore are still stored (${c.previousHomeMb} MB), kept until you delete them.")
            AkButton("Delete them", c::deletePreviousHome, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
        }
    }
    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        containerColor = colors.surf, titleContentColor = colors.text, textContentColor = colors.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Restore over your files?") },
        text = { Text("Restoring replaces the current files with the backup you choose. A safety copy of the current files is made first: they are kept aside until you delete them, so you can still get back to them.") },
        confirmButton = { AkButton("Choose backup\u2026", { confirmRestore = false; onRestore() }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Danger) },
        dismissButton = { AkButton("Cancel", { confirmRestore = false }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
}
