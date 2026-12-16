package dev.androkern.app.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.androkern.app.files.FilesAccess
import dev.androkern.app.files.FilesSettings
import dev.androkern.app.files.TransferController
import dev.androkern.app.files.XferState
import dev.androkern.app.setup.InfoNote
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.WorkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.installer.Layout
import dev.androkern.installer.files.DocPaths
import dev.androkern.installer.files.SharedStorage
import java.io.File
import java.nio.file.Files

/**
 * Settings > Files: how Linux and Android share files. The shared folder (`~/shared`, no permission needed), the optional
 * "All files access" (`~/Android`), import/export through the system file picker, and the opt-in link hand-off.
 * Terminals and the desktop pick up bind changes the next time they start.
 */
@Composable
fun FilesCard(layout: Layout) {
    val c = Ak.colors
    val ctx = LocalContext.current
    val settings = remember(layout) { FilesSettings(layout) }
    val xfer = remember(layout) { TransferController(ctx, layout) }
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    @Suppress("UNUSED_EXPRESSION") tick
    val allFiles = FilesAccess.allFilesGranted()
    var explain by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var exportSource by remember { mutableStateOf<File?>(null) }
    var urlOn by remember { mutableStateOf(settings.urlHandoff) }
    val sharedPath = FilesAccess.sharedDir(ctx)?.path?.substringAfter("/Android/", "")?.let { "Android/$it" }
    val installed = xfer.homeDir() != null

    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) xfer.importFiles(it) }
    val importFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(xfer::importFolder) }
    val exportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> val s = exportSource; if (uri != null && s != null) xfer.exportFolder(s, uri) }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri -> val s = exportSource; if (uri != null && s != null) xfer.exportFile(s, uri) }

    AkCard {
        Text("Files", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Move files between Android and Linux. Your Linux files stay private to AndroKern unless you share them here.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)

        StatusRow("Shared folder", "Linux sees it as ~/${SharedStorage.SHARED_NAME}. In Android, open Files and choose \"Shared with Linux\"." + (sharedPath?.let { "\n$it" } ?: ""), { if (sharedPath != null) Pill("On") else Pill("Unavailable", PillKind.Warn) })

        StatusRow("All files access", "Optional. Shows all of your phone's storage in Linux as ~/${SharedStorage.ALL_FILES_NAME}.", { if (allFiles) Pill("On") else Pill("Off", PillKind.Neutral) })
        AkButton(if (allFiles) "Manage in Android settings" else "Turn on…", { if (allFiles) openAllFilesSettings(ctx) else explain = true }, Modifier.fillMaxWidth(), BtnKind.Tonal)

        Text("Copy files", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
        when (val s = xfer.state) {
            is XferState.Running -> {
                Text(s.label, color = c.text, fontSize = 14.sp)
                WorkBar(s.fraction)
                if (s.detail.isNotEmpty()) Text(s.detail, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp)
                AkButton("Cancel", xfer::cancel, Modifier.fillMaxWidth(), BtnKind.Outline)
            }
            is XferState.Failed -> { InfoNote(s.message, error = true); AkButton("OK", xfer::dismiss, Modifier.fillMaxWidth()) }
            is XferState.Done -> { InfoNote(s.message); AkButton("OK", xfer::dismiss, Modifier.fillMaxWidth()) }
            XferState.Idle -> {
                Text("Import copies files into ~/${TransferController.IMPORT_DIR}; export copies a file or folder out. Nothing is overwritten, links are skipped.", color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
                AkButton("Import files…", { importFiles.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), BtnKind.Tonal, enabled = installed)
                AkButton("Import a folder…", { importFolder.launch(null) }, Modifier.fillMaxWidth(), BtnKind.Tonal, enabled = installed)
                AkButton("Export…", { picking = true }, Modifier.fillMaxWidth(), BtnKind.Tonal, enabled = installed)
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Open links in Android", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Web links opened from Linux go to your Android browser instead of Firefox. Needs the desktop add-on; applies to new sessions.", color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
            }
            Switch(urlOn, { urlOn = it; settings.urlHandoff = it; FilesAccess.syncUrlHandoff(ctx, layout) })
        }
    }

    if (explain) AlertDialog(
        onDismissRequest = { explain = false },
        containerColor = c.surf, titleContentColor = c.text, textContentColor = c.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Allow access to all files?") },
        text = {
            Text("Linux programs (and anything you install) will be able to read and change every file in your phone's shared storage: photos, downloads, documents. " +
                "Android asks you on the next screen. Files are case-insensitive there, cannot be run as programs, and cannot hold symbolic links or Linux permissions, " +
                "and large folders are slower than your Linux home. You can turn this off at any time. Restart your terminals to see ~/${SharedStorage.ALL_FILES_NAME}.")
        },
        confirmButton = { AkButton("Continue", { explain = false; settings.allFilesWanted = true; openAllFilesSettings(ctx) }, Modifier.widthIn(min = 120.dp)) },
        dismissButton = { AkButton("Not now", { explain = false }, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
    if (picking) xfer.homeDir()?.let { home ->
        HomePicker(home, onDismiss = { picking = false }, onPick = { f ->
            picking = false; exportSource = f
            if (f.isDirectory) exportFolder.launch(null) else exportFile.launch(f.name)
        })
    }
}

private fun openAllFilesSettings(ctx: android.content.Context) {
    val pkg = Uri.parse("package:${ctx.packageName}")
    try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: Exception) { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun StatusRow(title: String, body: String, pill: @Composable () -> Unit) {
    val c = Ak.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(body, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
        pill()
    }
}

/** Minimal browser of the Linux home to choose what to export: tap a folder to open it, tap a file to export it. Links and key folders are not listed. */
@Composable
private fun HomePicker(home: File, onDismiss: () -> Unit, onPick: (File) -> Unit) {
    val c = Ak.colors
    var dir by remember { mutableStateOf(home) }
    val entries = remember(dir) {
        dir.listFiles().orEmpty()
            .filter { !Files.isSymbolicLink(it.toPath()) && !(dir == home && it.name in DocPaths.HIDDEN_AT_HOME_TOP) && (it.isFile || it.isDirectory) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }
    val here = if (dir == home) "~" else "~/" + dir.relativeTo(home).path
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surf, titleContentColor = c.text, textContentColor = c.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Export from $here") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (dir != home) item { PickerRow("..  (up)", true) { dir = dir.parentFile ?: home } }
                if (entries.isEmpty()) item { Text("Empty", color = c.muted, fontSize = 14.sp, modifier = Modifier.padding(12.dp)) }
                items(entries, key = { it.name }) { f -> PickerRow(f.name + if (f.isDirectory) "/" else "", f.isDirectory) { if (f.isDirectory) dir = f else onPick(f) } }
            }
        },
        confirmButton = { if (dir != home) AkButton("Export this folder", { onPick(dir) }, Modifier.widthIn(min = 120.dp)) },
        dismissButton = { AkButton("Cancel", onDismiss, Modifier.widthIn(min = 120.dp), kind = BtnKind.Tonal) },
    )
}

@Composable
private fun PickerRow(label: String, folder: Boolean, onClick: () -> Unit) {
    val c = Ak.colors
    Text(label, color = if (folder) c.acc else c.text, fontFamily = MonoFamily, fontSize = 14.sp, maxLines = 1,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 13.dp))
}
