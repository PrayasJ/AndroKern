package dev.androkern.app.setup

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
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

/** The optional desktop step: what it costs, install, progress, and removal (which never touches the user's files). */
@Composable
fun AddonCard(c: AddonController, modifier: Modifier = Modifier) {
    var confirmRemove by remember { mutableStateOf(false) }
    val a = c.addon
    Column(modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(a.name, style = MaterialTheme.typography.titleMedium)
        when (val p = c.phase) {
            InstallPhase.Running -> {
                Text(if (c.removing) "Removing the desktop…" else "Installing: ${c.stage?.title ?: "starting"}", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (c.lastLine.isNotEmpty()) Text(c.lastLine, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            is InstallPhase.Failed -> {
                Text(p.message, color = MaterialTheme.colorScheme.error, maxLines = 6)
                Text("Nothing is lost; trying again continues where apt stopped.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = c::dismiss) { Text("OK") }
            }
            else -> if (c.installed) {
                Text("Installed. The desktop view itself arrives with the compositor (in development); the packages are ready.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { confirmRemove = true }) { Text("Remove desktop packages") }
            } else {
                Text("Adds the desktop, X11 app support, audio and the GPU libraries. About ${a.diskMb} MB of storage " +
                    "(${c.freeMb} MB free) and about ${a.ramMb} MB of RAM when running. Your files and the terminal are not affected. " +
                    "The desktop view itself is still in development: this installs the packages only.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = c::install, enabled = c.freeMb >= a.diskMb + 200) { Text("Install desktop") }
                if (c.freeMb < a.diskMb + 200) Text("Not enough free space.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remove the desktop packages?") },
        text = { Text("This frees about ${a.diskMb} MB. Your home folder, files and terminal stay as they are.") },
        confirmButton = { TextButton(onClick = { confirmRemove = false; c.remove() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
    )
}
