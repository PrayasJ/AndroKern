package dev.androkern.app.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill

/** Backup and restore of the user's files. [onBackup]/[onRestore] open the system file picker (the Activity owns the launchers). */
@Composable
fun BackupCard(c: BackupController, sessionsOpen: Boolean, onBackup: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ak.colors
    var confirmRestore by remember { mutableStateOf(false) }
    AkCard(modifier.widthIn(max = 560.dp)) {
        Text("Your files", style = MaterialTheme.typography.titleMedium)
        when (val p = c.phase) {
            InstallPhase.Running -> {
                val restoring = c.message.startsWith("Restor")
                Text(if (restoring) "Restoring your files" else "Backing up your files", style = MaterialTheme.typography.titleSmall)
                AkBar(null)
                Text(if (restoring) "your current files are kept aside" else "checksum on the fly", fontFamily = MonoFamily, fontSize = 12.sp, color = colors.muted)
            }
            is InstallPhase.Failed -> {
                InfoNote(p.message, error = true)
                AkButton("OK", c::dismiss, Modifier.fillMaxWidth())
            }
            InstallPhase.Done -> {
                val lines = c.message.lines()
                val sha = lines.firstOrNull { it.startsWith("SHA-256:") }?.removePrefix("SHA-256:")?.trim()
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(if (sha != null) "Saved" else "Restored")
                    Text(if (sha != null) "Backup saved" else "Files restored", style = MaterialTheme.typography.titleSmall)
                }
                if (sha != null) {
                    Text(lines.first(), style = MaterialTheme.typography.bodyMedium)
                    SelectionContainer {
                        Text("sha256 $sha", fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 17.sp, color = colors.muted,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.deep).padding(14.dp))
                    }
                    Text("Keep this checksum to verify the file later.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                } else {
                    Text(c.message, style = MaterialTheme.typography.bodyMedium)
                }
                AkButton("OK", c::dismiss, Modifier.fillMaxWidth())
            }
            InstallPhase.Idle -> {
                Text("Back up your home folder to a file you choose (a checksum is shown so you can verify it later), or restore one. " +
                    "Uninstalling the app or clearing its data deletes your files, so keep a backup somewhere safe.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                AkButton("Back up my files", onBackup, Modifier.fillMaxWidth())
                AkButton("Restore from a backup", { confirmRestore = true }, Modifier.fillMaxWidth(), kind = BtnKind.Outline, enabled = !sessionsOpen)
                if (sessionsOpen) Text("Close your terminals first (restoring replaces your files).", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
        }
        if (c.previousHomeMb >= 0 && c.phase !is InstallPhase.Running) {
            InfoNote("Your files from before the last restore are still stored (${c.previousHomeMb} MB), kept until you delete them.")
            AkButton("Delete them", c::deletePreviousHome, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
        }
    }
    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        containerColor = colors.surf, titleContentColor = colors.text, textContentColor = colors.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Restore over your files?") },
        text = { Text("Your current files are replaced by the backup you choose. They are kept aside until you delete them, so you can still get back to them.") },
        confirmButton = { AkButton("Choose backup…", { confirmRestore = false; onRestore() }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Danger) },
        dismissButton = { AkButton("Cancel", { confirmRestore = false }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
}
