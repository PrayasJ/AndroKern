package dev.androkern.app.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Backup and restore of the user's files. [onBackup]/[onRestore] open the system file picker (the Activity owns the launchers). */
@Composable
fun BackupCard(c: BackupController, sessionsOpen: Boolean, onBackup: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    var confirmRestore by remember { mutableStateOf(false) }
    Column(modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your files", style = MaterialTheme.typography.titleMedium)
        Text("Back up your home folder to a file you choose (a checksum is shown so you can verify it later), or restore one. " +
            "Uninstalling the app or clearing its data deletes your files, so keep a backup somewhere safe.", style = MaterialTheme.typography.bodyMedium)
        when (val p = c.phase) {
            InstallPhase.Running -> { Text(c.message); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            is InstallPhase.Failed -> { Text(p.message, color = MaterialTheme.colorScheme.error); Button(onClick = c::dismiss) { Text("OK") } }
            InstallPhase.Done -> { Text(c.message); Button(onClick = c::dismiss) { Text("OK") } }
            InstallPhase.Idle -> {
                Button(onClick = onBackup) { Text("Back up my files") }
                OutlinedButton(onClick = { confirmRestore = true }, enabled = !sessionsOpen) { Text("Restore from a backup") }
                if (sessionsOpen) Text("Close your terminals first (restoring replaces your files).", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (c.previousHomeMb >= 0 && c.phase !is InstallPhase.Running) {
            Text("Your files from before the last restore are still stored (${c.previousHomeMb} MB).", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = c::deletePreviousHome) { Text("Delete them") }
        }
    }
    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        title = { Text("Restore from a backup?") },
        text = { Text("Your current files are replaced by the backup. They are kept aside until you delete them, so you can still get back to them.") },
        confirmButton = { TextButton(onClick = { confirmRestore = false; onRestore() }) { Text("Choose backup…") } },
        dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } },
    )
}
