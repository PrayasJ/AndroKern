package dev.androkern.app.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.androkern.installer.GpuStage
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.LogBox
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StageState
import dev.androkern.app.ui.WorkBar

/**
 * "GPU acceleration" inside the Desktop card (shown once the desktop is installed): install, update and remove the private
 * Turnip + Zink build. The session script switches to it by itself the next time the desktop starts.
 */
@Composable
fun GpuSection(g: GpuController, modifier: Modifier = Modifier) {
    val colors = Ak.colors
    var confirmRemove by remember { mutableStateOf(false) }
    val c = g.component
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("GPU acceleration", style = MaterialTheme.typography.titleSmall)
                Text("Turnip + Zink", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
            when {
                g.phase is InstallPhase.Running -> {}
                g.needsUpdate -> Pill("Update available", PillKind.Warn)
                g.installed -> Pill("On")
                else -> Pill("Not installed", PillKind.Neutral)
            }
        }
        when (val p = g.phase) {
            InstallPhase.Running -> GpuWorking(g)
            is InstallPhase.Failed -> {
                HexStateMark(HexState.Failed, 48.dp)
                InfoNote(p.message, error = true, maxLines = 6)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AkButton("Try again", { g.dismiss(); if (g.removing) g.remove() else g.install() }, Modifier.weight(1f))
                    AkButton("OK", g::dismiss, Modifier.weight(1f), kind = BtnKind.Tonal)
                }
            }
            else -> {
                Text(
                    if (g.installed) "Graphics use this device's GPU. The desktop picks it automatically each time it starts."
                    else "Lets desktop apps use this device's GPU. Without it the desktop uses software rendering, which is slower and uses more battery. About ${g.downloadMb} MB to download, ${c.diskMb} MB on disk.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.muted,
                )
                if (g.overridden) InfoNote("Developer override: the package comes from a local URL and is not checksum-verified.")
                if (!g.installed || g.needsUpdate) {
                    AkButton(if (g.needsUpdate) "Update GPU acceleration" else "Install GPU acceleration", g::install, Modifier.fillMaxWidth(), enabled = g.enoughSpace)
                    if (!g.enoughSpace) Text("Not enough free space.", color = colors.red, style = MaterialTheme.typography.bodySmall)
                }
                if (g.installed) AkButton("Remove GPU acceleration", { confirmRemove = true }, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
            }
        }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = colors.surf, titleContentColor = colors.text, textContentColor = colors.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Remove GPU acceleration?") },
        text = { Text("The desktop goes back to software rendering. Your files and the desktop packages stay as they are.") },
        confirmButton = { AkButton("Remove", { confirmRemove = false; g.remove() }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Danger) },
        dismissButton = { AkButton("Cancel", { confirmRemove = false }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
}

@Composable
private fun GpuWorking(g: GpuController) {
    val colors = Ak.colors
    if (g.removing) {
        StageRow("Removing GPU acceleration", StageState.Active, null)
        WorkBar(null)
        return
    }
    val stages = GpuStage.values()
    val current = g.stage?.ordinal ?: 0
    Column {
        for (s in stages) {
            val state = when { s.ordinal < current -> StageState.Done; s.ordinal == current -> StageState.Active; else -> StageState.Pending }
            val detail = when {
                s == GpuStage.DOWNLOAD && state == StageState.Active && g.bytesTotal > 0 -> "${g.bytesDone / (1 shl 20)} of ${g.bytesTotal / (1 shl 20)} MB"
                s == GpuStage.PREFLIGHT -> "${g.freeMb} MB free"
                else -> null
            }
            StageRow(s.title, state, detail)
        }
    }
    WorkBar(if (g.stage == GpuStage.DOWNLOAD && g.bytesTotal > 0) g.bytesDone.toFloat() / g.bytesTotal else null)
    if (g.lastLine.isNotEmpty()) LogBox(g.lastLine)
    Text("Keep AndroKern open until this finishes. If it is stopped, trying again continues where it stopped.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
}
