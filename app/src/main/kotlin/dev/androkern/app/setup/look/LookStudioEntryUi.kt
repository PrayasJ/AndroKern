package dev.androkern.app.setup.look

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.androkern.app.desktop.Desktop
import dev.androkern.app.desktop.DesktopService
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.setup.AddonController
import dev.androkern.app.setup.AppChoicePicker
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.FlowNotice
import dev.androkern.installer.Layout

/**
 * Opens the Look Studio from Settings. MainActivity provides it only while the desktop add-on is installed and a backend is
 * plugged in ([LookBackends.available]); null hides the entry card.
 */
val LocalLookStudioLauncher = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Settings > Appearance and Desktop: the card that opens the studio. Draws nothing when the studio is not available. */
@Composable
fun LookStudioEntryCard(modifier: Modifier = Modifier) {
    val open = LocalLookStudioLauncher.current ?: return
    AkCard(modifier.fillMaxWidth()) {
        Text("Desktop look", style = MaterialTheme.typography.titleMedium)
        Text("Pick widgets, icons, fonts, panel, windows and more, and see each change on your real desktop.", style = MaterialTheme.typography.bodyMedium, color = Ak.colors.muted)
        AkButton("Open Look Studio", open, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
}

/**
 * The studio as the app uses it: builds the model on the engine backend, follows the real desktop session for the preview and
 * hosts the app picker. Starting the preview starts the desktop service; leaving stops it again if the studio started it.
 * [onClose] is called after Skip or Done (and at once when no backend is plugged in).
 */
@Composable
fun LookStudioHost(layout: Layout, addon: AddonController, onClose: () -> Unit, modifier: Modifier = Modifier, stepLabel: String? = null) {
    val context = LocalContext.current
    val backend = remember { LookBackends.factory?.invoke(context, layout) }
    if (backend == null) { LaunchedEffect(Unit) { onClose() }; return }
    val model = remember { LookStudioModel(backend) }
    // The compositor-only chrome scene needs the layout (socket directory) even before any session exists.
    SideEffect { Desktop.layout = layout }
    val session by Desktop.state.collectAsState()
    var requested by remember { mutableStateOf(false) }
    val wasRunning = remember { Desktop.state.value is DesktopState.Starting || Desktop.state.value is DesktopState.Running }
    val start = {
        requested = true
        if (!(session is DesktopState.Starting || session is DesktopState.Running)) DesktopService.start(context, layout)
        model.startPreview()
    }
    // A session that was already running (the user opened the studio from Settings) needs no button.
    DisposableEffect(Unit) { onDispose { if (requested && !wasRunning) DesktopService.stop(context) } }
    // The demo scene goes off and the committed look's title bars stay on the compositor for the real session.
    val finish = { model.leave(); onClose() }
    LookStudioScreen(
        model, previewStateFor(session, Desktop.available, requested), start, finish, modifier, stepLabel = stepLabel,
        appsContent = { AppsPanel(addon) },
    )
}

/** The Apps area: the browser and editor pickers of the desktop add-on, with an explicit button because installing is not instant. */
@Composable
private fun AppsPanel(addon: AddonController) {
    var desired by remember(addon.selected) { mutableStateOf(addon.selected) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppChoicePicker(addon.apps, desired, { desired = it }, enabled = !addon.changingApps)
        if (addon.changingApps) FlowNotice("Changing apps\u2026 this keeps running if you leave.")
        else if (desired != addon.selected) AkButton("Apply app changes", { addon.applyApps(desired) }, Modifier.fillMaxWidth())
    }
}
