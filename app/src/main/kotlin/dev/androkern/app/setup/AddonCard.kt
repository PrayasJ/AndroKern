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
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.LogBox
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StageState
import dev.androkern.app.ui.WorkBar
import dev.androkern.installer.AddonRunner
import dev.androkern.installer.AddonStage

/** The optional desktop step: what it costs, install, progress, and removal (which never touches the user's files). */
@Composable
fun AddonCard(c: AddonController, modifier: Modifier = Modifier, embedded: Boolean = false, desktopReady: Boolean = false) {
    val colors = Ak.colors
    var confirmRemove by remember { mutableStateOf(false) }
    val a = c.addon
    // The apps picked before the desktop exists (Firefox is pre-selected, as it was before the choice) and the pending change once it does.
    var chosen by remember { mutableStateOf(AddonRunner.DEFAULT_APPS) }
    var desired by remember(c.selected) { mutableStateOf(c.selected) }
    val setupMb = AppChoices.totalMb(a.diskMb, c.apps, chosen)
    val enoughSpace = c.freeMb >= setupMb + 200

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
                HexStateMark(HexState.Failed, 48.dp)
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
                AppsSection(c, desired, { desired = it })
                GpuSection(c.gpu)
                AkButton("Remove desktop packages", { confirmRemove = true }, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
            } else {
                Text("A full XFCE desktop for when you want more than a terminal. Add it now or leave it for later.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (line in listOf("XFCE desktop and terminal", "X11 app support (Xwayland)", "Audio and fonts", "GPU libraries (Vulkan, Mesa)")) CheckLine(line)
                }
                AppChoicePicker(c.apps, chosen, { chosen = it })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("$setupMb MB", "download and disk", Modifier.weight(1f))
                    StatTile("${a.ramMb} MB", "memory while running", Modifier.weight(1f))
                }
                Text("${c.freeMb} MB free on this device", style = MaterialTheme.typography.bodySmall, color = if (enoughSpace) colors.muted else colors.red, fontFamily = MonoFamily)
                InfoNote(if (desktopReady) "The desktop is early: touch and window handling are still being polished. Removing the packages later never touches your files." else "The desktop view is not available in this build: this installs the packages only. Removing them later never touches your files.")
                AkButton("Set up desktop", { c.install(chosen) }, Modifier.fillMaxWidth(), enabled = enoughSpace)
                if (!enoughSpace) Text("Not enough free space.", color = colors.red, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = colors.surf, titleContentColor = colors.text, textContentColor = colors.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Remove the desktop packages?") },
        text = { Text("This frees roughly ${AppChoices.totalMb(a.diskMb, c.apps, c.selected)} MB, including the apps (${AppChoices.summary(c.apps, c.selected)}). Your home folder, files, browser profiles and terminal stay as they are.") },
        confirmButton = { AkButton("Remove", { confirmRemove = false; c.remove() }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Danger) },
        dismissButton = { AkButton("Cancel", { confirmRemove = false }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
}

/** Installed desktop: which apps are there, and the same choice as at setup to add or remove some (applied with one button). */
@Composable
private fun AppsSection(c: AddonController, desired: Set<String>, onChange: (Set<String>) -> Unit) {
    val colors = Ak.colors
    val added = c.apps.filter { it.id in desired && it.id !in c.selected }
    val dropped = c.apps.filter { it.id !in desired && it.id in c.selected }
    val needMb = added.sumOf { it.diskMb } + 200
    val enough = added.isEmpty() || c.freeMb >= needMb
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Apps", style = MaterialTheme.typography.titleMedium)
        Text(AppChoices.summary(c.apps, c.selected), style = MaterialTheme.typography.bodySmall, color = colors.muted)
        AppChoicePicker(c.apps, desired, onChange)
        if (added.isNotEmpty() || dropped.isNotEmpty()) {
            val parts = buildList {
                if (added.isNotEmpty()) add("Adds ${added.joinToString(", ") { it.name }} (about ${added.sumOf { it.diskMb }} MB).")
                if (dropped.isNotEmpty()) add("Removes ${dropped.joinToString(", ") { it.name }}; your profiles, settings and projects in your home folder are kept.")
            }
            InfoNote(parts.joinToString(" "))
            AkButton("Apply changes", { c.applyApps(desired) }, Modifier.fillMaxWidth(), enabled = enough)
            if (!enough) Text("Not enough free space.", color = colors.red, style = MaterialTheme.typography.bodySmall)
            AkButton("Undo", { onChange(c.selected) }, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
        }
    }
}

@Composable
private fun Working(c: AddonController) {
    val colors = Ak.colors
    val a = c.addon
    if (c.removing) {
        StageRow("Removing the desktop", StageState.Active, "apt marks the desktop packages for removal and cleans up")
    } else {
        // The download row only exists for jobs with a tarball app (Zed); the others come through apt in the packages row.
        val stages = AddonStage.values().filter { it != AddonStage.APPS || c.hasAppDownload || c.stage == AddonStage.APPS }
        val current = c.stage?.ordinal ?: 0
        Text(when { c.changingApps -> "Changing apps"; c.repairing -> "Updating the desktop"; else -> "Setting up the desktop" }, style = MaterialTheme.typography.titleSmall)
        Column {
            for (s in stages) {
                val state = when { s.ordinal < current -> StageState.Done; s.ordinal == current -> StageState.Active; else -> StageState.Pending }
                val detail = when (s) {
                    AddonStage.PREFLIGHT -> "${c.freeMb} MB free"
                    AddonStage.PACKAGES -> if (c.changingApps) "apt adds and removes only the apps' packages" else (if (c.repairing) c.missing else a.packages).let { l ->
                        if (l.size <= 2) l.joinToString(", ") else l.take(2).joinToString(", ") + ", and ${l.size - 2} more"
                    }
                    AddonStage.APPS -> c.progress?.let { "${(it * 100).toInt()}%" }
                    AddonStage.FINALIZE -> null
                }
                StageRow(if (c.changingApps && s == AddonStage.PACKAGES) "Installing and removing packages" else s.title, state, detail)
            }
        }
    }
    WorkBar(if (c.stage == AddonStage.APPS) c.progress else null)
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
