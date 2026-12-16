package dev.androkern.app.setup.look

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.FlowNotice
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind

/**
 * Make it yours: the optional step after the desktop is installed (and the page behind Settings > Appearance / Desktop). The
 * real desktop is the preview; every choice applies to it at once. Skip is at the top and always works; Back is Skip too.
 * [onFinish] is called after Skip or Done (the model has already told the engine).
 *
 * Tablet and landscape: preview left, choices right. Phone: preview on top (about 40 % of the height, collapsible), chips and
 * options below.
 */
@Composable
fun LookStudioScreen(
    model: LookStudioModel, preview: PreviewState, onStartPreview: () -> Unit, onFinish: () -> Unit,
    modifier: Modifier = Modifier, appsContent: (@Composable () -> Unit)? = null, chromePreview: (@Composable (Modifier) -> Unit)? = null,
    /** Shown in the title area: "Step 5 of 5" in the setup flow, nothing in Settings. */
    stepLabel: String? = null,
) {
    val c = Ak.colors
    val cfg = LocalConfiguration.current
    val layout = LookLayout.kind(cfg.screenWidthDp, cfg.screenHeightDp)
    var areaName by rememberSaveable { mutableStateOf(LookArea.APPEARANCE.name) }
    val area = LookArea.valueOf(areaName)
    var previewOpen by rememberSaveable { mutableStateOf(true) }
    val skip = { model.skip(); onFinish() }
    BackHandler(onBack = skip)

    Column(modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TopBar(stepLabel, skip)
        Box(Modifier.weight(1f)) {
            if (layout == LookLayoutKind.SideBySide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.25f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LookPreview(model, preview, onStartPreview, Modifier.fillMaxWidth(), chromePreview)
                    PreviewCaption(model, preview)
                }
                Controls(model, area, { areaName = it.name }, 2, appsContent, Modifier.weight(1f))
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (previewOpen) Box(Modifier.fillMaxWidth().height(LookLayout.previewHeightDp(cfg.screenHeightDp).dp), contentAlignment = Alignment.Center) {
                    LookPreview(model, preview, onStartPreview, Modifier.fillMaxSize(), chromePreview)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PreviewCaption(model, preview) }
                    TextAction(if (previewOpen) "Hide preview" else "Show preview", if (previewOpen) "Hide the preview" else "Show the preview") { previewOpen = !previewOpen }
                }
                Controls(model, area, { areaName = it.name }, 2, appsContent, Modifier.weight(1f))
            }
        }
        BottomBar(model, onReset = model::reset, onDone = { model.done(); onFinish() })
    }
}

@Composable
private fun TopBar(stepLabel: String?, onSkip: () -> Unit) {
    val c = Ak.colors
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Make it yours", style = MaterialTheme.typography.titleLarge, color = c.text, maxLines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("Optional", PillKind.Neutral)
                if (stepLabel != null) Text(stepLabel, style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
        TextAction("Skip, use defaults", "Skip and use the default look", onSkip)
    }
}

@Composable
private fun PreviewCaption(model: LookStudioModel, preview: PreviewState) {
    val c = Ak.colors
    val text = when {
        preview == PreviewState.Live && model.peeking -> "Showing before. Let go to see your choice."
        preview == PreviewState.Live -> if (model.previous != null) "Live desktop. Press and hold it to compare." else "Live desktop. Every choice shows here at once."
        else -> "The picture is a real render of the nearest look."
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = c.muted)
}

/** Presets, area chips and the options of the current area, in one scroll. */
@Composable
private fun Controls(model: LookStudioModel, area: LookArea, onArea: (LookArea) -> Unit, columns: Int, appsContent: (@Composable () -> Unit)?, modifier: Modifier) {
    val c = Ak.colors
    val next = LookArea.values().getOrNull(area.ordinal + 1)
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PresetRow(model)
        AreaChips(model, area, onArea)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(area.label, style = MaterialTheme.typography.titleMedium)
            Text(area.blurb, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        RestartBanner(model)
        NotesStrip(model, area)
        when (area) {
            LookArea.APPEARANCE -> { OptionGrid(model, LookCatalog.options(area), columns); AccentRow(model) }
            LookArea.PANEL -> { OptionGrid(model, LookCatalog.options(area), columns); PanelSizeRow(model) }
            LookArea.APPS -> if (appsContent != null) appsContent() else FlowNotice("Browser and editor choices appear here once the desktop is installed.")
            else -> OptionGrid(model, LookCatalog.options(area), columns)
        }
        if (next != null) AkButton(if (model.customised(area)) "Next: ${next.label}" else "Skip ${area.label.lowercase()}, next: ${next.label}", { onArea(next) }, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
}

@Composable
private fun BottomBar(model: LookStudioModel, onReset: () -> Unit, onDone: () -> Unit) {
    val c = Ak.colors
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val total = model.totalMb()
        if (total > 0 || model.busy) Text(
            (if (model.busy) "Installing\u2026 " else "") + if (total > 0) "Downloads for your choices: +$total MB, ${model.freeMb} MB free." else "",
            style = MaterialTheme.typography.bodySmall, color = if (model.freeMb < total + LOOK_SPACE_MARGIN_MB) c.red else c.muted,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AkButton("Reset to defaults", onReset, Modifier.weight(1f), BtnKind.Tonal)
            AkButton(if (model.busy) "Done, skip pending" else "Done", onDone, Modifier.weight(1f))
        }
    }
}
