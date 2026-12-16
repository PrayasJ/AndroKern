package dev.androkern.app.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.LogBox
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StageState
import dev.androkern.installer.AddonStage

/** The optional desktop step: what it costs, install, progress, and removal (which never touches the user's files). */
@Composable
fun AddonCard(c: AddonController, modifier: Modifier = Modifier, embedded: Boolean = false, desktopReady: Boolean = false) {
    val colors = Ak.colors
    var confirmRemove by remember { mutableStateOf(false) }
    val a = c.addon
    val enoughSpace = c.freeMb >= a.diskMb + 200

    // Embedded in the home screen's Desktop card: that card supplies the frame and the title.
    val frame: @Composable (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) -> Unit = { body ->
        if (embedded) Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp), content = body)
        else AkCard(modifier.widthIn(max = 560.dp), content = body)
    }
    frame {
        if (!embedded) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Desktop", style = MaterialTheme.typography.titleMedium)
                Text(a.name, style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
            if (c.installed && c.phase !is InstallPhase.Running) Pill("Installed")
        }
        when (val p = c.phase) {
            InstallPhase.Running -> Working(c)
            is InstallPhase.Failed -> {
                InfoNote(p.message, error = true, maxLines = 6)
                Text("Nothing is lost; trying again continues where apt stopped.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                AkButton("OK", c::dismiss, Modifier.fillMaxWidth())
            }
            else -> if (c.installed) {
                Text("The desktop packages are installed and ready. Your files and the terminal are not affected.", style = MaterialTheme.typography.bodyMedium)
                if (!desktopReady) InfoNote("The desktop view itself is still in development; for now nothing opens it.")
                if (c.needsRepair) {
                    // A newer app version asks for more packages than this install has: offer to add exactly those.
                    val shown = c.missing.take(4).joinToString(", ") + if (c.missing.size > 4) ", and ${c.missing.size - 4} more" else ""
                    InfoNote(
                        if (c.repairUnverified) "This desktop was set up by an older version. Updating checks it and installs anything missing; nothing is removed."
                        else "Update available: this version adds $shown. Your files are not affected.",
                    )
                    val enoughForRepair = c.freeMb >= 400
                    AkButton("Update desktop", c::repair, Modifier.fillMaxWidth(), enabled = enoughForRepair)
                    if (!enoughForRepair) Text("Not enough free space.", color = colors.red, style = MaterialTheme.typography.bodySmall)
                }
                GpuSection(c.gpu)
                AkButton("Remove desktop packages", { confirmRemove = true }, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
            } else {
                Text("A full XFCE desktop for when you want more than a terminal. Add it now or leave it for later.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (line in listOf("XFCE desktop and terminal", "X11 app support (Xwayland)", "Audio and fonts", "GPU libraries (Vulkan, Mesa)")) CheckLine(line)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("${a.diskMb} MB", "download and disk", Modifier.weight(1f))
                    StatTile("${a.ramMb} MB", "memory while running", Modifier.weight(1f))
                }
                Text("${c.freeMb} MB free on this device", style = MaterialTheme.typography.bodySmall, color = if (enoughSpace) colors.muted else colors.red, fontFamily = MonoFamily)
                InfoNote(if (desktopReady) "The desktop is early: touch and window handling are still being polished. Removing the packages later never touches your files." else "The desktop view is not available in this build: this installs the packages only. Removing them later never touches your files.")
                AkButton("Set up desktop", c::install, Modifier.fillMaxWidth(), enabled = enoughSpace)
                if (!enoughSpace) Text("Not enough free space.", color = colors.red, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = colors.surf, titleContentColor = colors.text, textContentColor = colors.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Remove the desktop packages?") },
        text = { Text("This frees roughly ${a.diskMb} MB. Your home folder, files and terminal stay as they are.") },
        confirmButton = { AkButton("Remove", { confirmRemove = false; c.remove() }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Danger) },
        dismissButton = { AkButton("Cancel", { confirmRemove = false }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
}

@Composable
private fun Working(c: AddonController) {
    val colors = Ak.colors
    val a = c.addon
    if (c.removing) {
        StageRow("Removing the desktop", StageState.Active, "apt marks the desktop packages for removal and cleans up")
    } else {
        val stages = AddonStage.values()
        val current = c.stage?.ordinal ?: 0
        Text(if (c.repairing) "Updating the desktop" else "Setting up the desktop", style = MaterialTheme.typography.titleSmall)
        Column {
            for (s in stages) {
                val state = when { s.ordinal < current -> StageState.Done; s.ordinal == current -> StageState.Active; else -> StageState.Pending }
                val detail = when (s) {
                    AddonStage.PREFLIGHT -> "${c.freeMb} MB free"
                    AddonStage.PACKAGES -> (if (c.repairing) c.missing else a.packages).let { l ->
                        if (l.size <= 2) l.joinToString(", ") else l.take(2).joinToString(", ") + ", and ${l.size - 2} more"
                    }
                    AddonStage.FINALIZE -> null
                }
                StageRow(s.title, state, detail)
            }
        }
    }
    AkBar(null)
    if (c.lastLine.isNotEmpty()) LogBox(c.lastLine)
    Text("Keep AndroKern open until this finishes. If it is stopped, trying again continues where apt stopped.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
}

/** A rounded note on a quieter surface: a hint, or (with [error]) a failure message. */
@Composable
internal fun InfoNote(text: String, modifier: Modifier = Modifier, error: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    val colors = Ak.colors
    Text(text, color = if (error) colors.red else colors.muted, style = MaterialTheme.typography.bodySmall, maxLines = maxLines,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (error) colors.redTint else colors.surf2).padding(14.dp))
}

@Composable
private fun CheckLine(text: String) {
    val colors = Ak.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "Included: $text" }) {
        Text("✓", color = colors.acc, style = MaterialTheme.typography.labelLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    val colors = Ak.colors
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(colors.surf2).padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, fontFamily = MonoFamily, fontSize = 20.sp, color = colors.text, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.muted)
    }
}
