package dev.androkern.app.setup.look

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.FlowNotice
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind

/** Presets row: one tile per look with the real render as its picture. Tapping sets every area at once. */
@Composable
fun PresetRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Start from a look", style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.selectableGroup()) {
            items(LookCatalog.presets, key = { it.id }) { p ->
                val on = LookCatalog.presets.firstOrNull { it.choices.all { (a, o) -> model.choices[a] == o } && it.accent == model.accent && it.panelSize == model.panelSize }?.id == p.id
                val shape = RoundedCornerShape(14.dp)
                val res = remember(p.look) { context.resources.getIdentifier("look_still_" + p.look.replace('-', '_'), "drawable", context.packageName) }
                Column(
                    Modifier.width(132.dp).clip(shape).background(if (on) c.accTint else c.surf2).border(if (on) 2.dp else 1.dp, if (on) c.acc else c.line, shape)
                        .selectable(on, role = Role.RadioButton, onClick = { model.applyPreset(p.id) })
                        .semantics { contentDescription = "Look ${p.name}, ${p.tag}" }.padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (res != 0) Image(painterResource(res), null, Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                    else Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(10.dp)).background(c.line))
                    Text(p.name, style = MaterialTheme.typography.labelMedium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    Text(p.tag, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.dp))
                }
            }
        }
    }
}

/** The area tabs: horizontal chips, a dot on the ones the user changed. */
@Composable
fun AreaChips(model: LookStudioModel, current: LookArea, onPick: (LookArea) -> Unit, modifier: Modifier = Modifier) {
    val c = Ak.colors
    LazyRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(LookArea.values().toList(), key = { it.name }) { a ->
            val on = a == current
            val changed = model.customised(a)
            val shape = CircleShape
            Row(
                Modifier.heightIn(min = 48.dp).clip(shape).background(if (on) c.accTint else c.surf2).border(if (on) 2.dp else 1.dp, if (on) c.acc else c.line, shape)
                    .selectable(on, role = Role.Tab, onClick = { onPick(a) })
                    .semantics { contentDescription = a.label + if (changed) ", changed" else "" }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(a.label, style = MaterialTheme.typography.labelLarge, color = if (on) c.acc else c.text, maxLines = 1)
                if (changed) Box(Modifier.size(8.dp).clip(CircleShape).background(c.acc))
            }
        }
    }
}

/** A small coloured strip: the colours of an option, in order. */
@Composable
fun SwatchStrip(colors: List<Long>, modifier: Modifier = Modifier) {
    val c = Ak.colors
    Row(modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, c.line, RoundedCornerShape(8.dp))) {
        for (argb in colors) Box(Modifier.weight(1f).fillMaxWidth().height(28.dp).background(Color(argb)))
    }
}

/** One option: swatches, name, a Popular pill, the one-line character, the size or install state. */
@Composable
fun OptionCard(model: LookStudioModel, o: LookOption, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val on = model.isSelected(o.id)
    val waiting = model.isPending(o.id)
    val install = model.installOf(o.id)
    val reason = model.disabledReason(o.id)
    val shape = RoundedCornerShape(16.dp)
    val stateText = installDescription(model, o, install)
    Column(
        modifier.heightIn(min = 48.dp).clip(shape).background(if (on) c.accTint else c.surf2)
            .border(BorderStroke(if (on || waiting) 2.dp else 1.dp, if (on) c.acc else if (waiting) c.blue else c.line), shape)
            .selectable(on, role = Role.RadioButton, onClick = { model.select(o.id) })
            .semantics {
                contentDescription = buildString {
                    append(o.name); if (o.popular) append(", popular"); append(". "); append(o.character); append(" "); append(stateText)
                    if (reason != null) append(" ").append(reason)
                }
                if (on) selected = true
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SwatchStrip(o.swatch)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(o.name, style = MaterialTheme.typography.titleSmall, color = c.text, modifier = Modifier.weight(1f, fill = false), maxLines = 2)
            if (o.popular) Pill("Popular")
        }
        Text(o.character, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 3)
        o.chrome?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.muted) }
        when (val s = install) {
            is OptionInstall.Installing -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AkBar(s.fraction, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.fraction == null) "Installing\u2026" else "Installing ${(s.fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = c.blue, modifier = Modifier.weight(1f))
                    TextAction("Cancel", "Cancel installing ${o.name}") { model.cancel(o.id) }
                }
            }
            is OptionInstall.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Download failed. ${s.message}", style = MaterialTheme.typography.labelSmall, color = c.red)
                TextAction("Retry", "Retry installing ${o.name}") { model.retry(o.id) }
            }
            is OptionInstall.NoSpace -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Not enough space: needs ${s.needMb} MB, ${s.freeMb} MB free.", style = MaterialTheme.typography.labelSmall, color = c.red)
                TextAction("Check again", "Check space again for ${o.name}") { model.retry(o.id) }
            }
            else -> Text(model.sizeLabel(o.id), style = MaterialTheme.typography.labelMedium, color = if (model.sizeMb(o.id) == 0) c.acc else c.text)
        }
        if (reason != null && !on) Text(reason, style = MaterialTheme.typography.labelSmall, color = c.amber)
        if (!o.live) Text("Applies after restart", style = MaterialTheme.typography.labelSmall, color = c.muted)
    }
}

private fun installDescription(model: LookStudioModel, o: LookOption, s: OptionInstall): String = when (s) {
    is OptionInstall.Installing -> "Installing."
    is OptionInstall.Failed -> "Download failed."
    is OptionInstall.NoSpace -> "Not enough space."
    else -> model.sizeLabel(o.id) + "."
}

/** A 48 dp text button (Cancel, Retry). */
@Composable
fun TextAction(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = Ak.colors.acc) }
}

/** Options in a grid of [columns] equal cards (a plain column of rows: it sits inside the page's own scroll). */
@Composable
fun OptionGrid(model: LookStudioModel, options: List<LookOption>, columns: Int, modifier: Modifier = Modifier) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in options.chunked(columns)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (o in row) OptionCard(model, o, Modifier.weight(1f))
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Accent colours (Appearance): round swatches, 48 dp each; greyed with a reason when the widget theme has a fixed palette. */
@Composable
fun AccentRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val enabled = model.accentEnabled
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Accent colour", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (a in LookCatalog.accents) {
                val on = a.id == model.accent
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .selectable(on, enabled = enabled, role = Role.RadioButton, onClick = { model.chooseAccent(a.id) })
                        .semantics { contentDescription = "Accent ${a.name}" + if (!enabled) ", not available with these widgets" else "" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(34.dp).clip(CircleShape).background(Color(a.argb).copy(alpha = if (enabled) 1f else .35f))
                        .border(if (on) 3.dp else 1.dp, if (on) c.text else c.line, CircleShape))
                }
            }
        }
        if (!enabled) Text("Accent colours work with the AndroKern widgets. The other themes bring their own.", style = MaterialTheme.typography.bodySmall, color = c.muted)
    }
}

/** Panel touch size S / M / L (a segmented control with 48 dp segments). */
@Composable
fun PanelSizeRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    val c = Ak.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Touch size", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.selectableGroup().clip(RoundedCornerShape(14.dp)).border(1.dp, c.line, RoundedCornerShape(14.dp))) {
            for (s in PanelSize.values()) {
                val on = s == model.panelSize
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).background(if (on) c.accTint else c.surf2)
                        .selectable(on, role = Role.RadioButton, onClick = { model.chooseSize(s) })
                        .semantics { contentDescription = "Panel size ${s.label}, ${s.px} pixels" },
                    contentAlignment = Alignment.Center,
                ) { Text("${s.label} \u00b7 ${s.px}", style = MaterialTheme.typography.labelLarge, color = if (on) c.acc else c.text) }
            }
        }
    }
}

/** "Applies after restart" with the button, shown when a changed area only reaches apps started afterwards. */
@Composable
fun RestartBanner(model: LookStudioModel, modifier: Modifier = Modifier) {
    if (!model.restartNeeded) return
    val names = model.restartAreasNow.joinToString(", ") { it.label.lowercase() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowNotice("Applies after restart: $names. Open apps keep the old look until they are restarted.", warn = true)
        AkButton("Restart apps", model::restartApps, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
}

/** The rules' quiet notes ("Widgets changed to AndroKern ...") and the soft hint of the current area. */
@Composable
fun NotesStrip(model: LookStudioModel, area: LookArea, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (n in model.notes) FlowNotice(n.reason)
        model.hint(area)?.let { FlowNotice(it) }
    }
}
