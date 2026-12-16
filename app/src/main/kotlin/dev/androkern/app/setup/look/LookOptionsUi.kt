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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.FlowNotice
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.WorkBar

/** Presets row: one tile per look with the real render as its picture. Tapping sets every area at once. */
@Composable
fun PresetRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val context = LocalContext.current
    val active = model.data.presets.firstOrNull { p ->
        model.data.resolve(p).all { (a, o) -> model.choices[a] == o } && p.accentHex.equals(model.accent, true) && p.touch == model.touch &&
            p.textSize == model.textSize && p.cursorSize == model.cursorSize
    }?.id
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Start from a look", style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.selectableGroup()) {
            items(model.data.presets, key = { it.id }) { p ->
                val on = active == p.id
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
                    Text(p.tag, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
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
        items(LookArea.tabs.filter { it == LookArea.APPS || model.data.has(it) }, key = { it.name }) { a ->
            val on = a == current
            val changed = model.customised(a)
            val busy = model.pending.keys.any { it.tab == a }
            Row(
                Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (on) c.accTint else c.surf2).border(if (on) 2.dp else 1.dp, if (on) c.acc else c.line, CircleShape)
                    .selectable(on, role = Role.Tab, onClick = { onPick(a) })
                    .semantics { contentDescription = a.label + (if (changed) ", changed" else "") + (if (busy) ", installing" else "") }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(a.label, style = MaterialTheme.typography.labelLarge, color = if (on) c.acc else c.text, maxLines = 1)
                if (busy) Box(Modifier.size(8.dp).clip(CircleShape).background(c.blue))
                else if (changed) Box(Modifier.size(8.dp).clip(CircleShape).background(c.acc))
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

/** One option: swatches, name, a Popular pill, the one-line character, the size BEFORE choosing, then the fetch or its result. */
@Composable
fun OptionCard(model: LookStudioModel, o: LookOption, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val on = model.isSelected(o.id)
    val waiting = model.isPending(o.id)
    val install = model.installOf(o.id)
    val reason = model.disabledReason(o.id)
    val shape = RoundedCornerShape(16.dp)
    val sizeLine = model.sizeLine(o.id)
    Column(
        modifier.heightIn(min = 48.dp).clip(shape).background(if (on) c.accTint else c.surf2)
            .border(BorderStroke(if (on || waiting) 2.dp else 1.dp, if (on) c.acc else if (waiting) c.blue else c.line), shape)
            .selectable(on, role = Role.RadioButton, onClick = { model.select(o.id) })
            .semantics { contentDescription = optionDescription(model, o, install, sizeLine, reason) }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SwatchStrip(o.swatch)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(o.name, style = MaterialTheme.typography.titleSmall, color = c.text, modifier = Modifier.weight(1f, fill = false), maxLines = 2)
            if (o.popular) Pill("Popular")
        }
        Text(o.character, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 3)
        o.chromeLine?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.muted) }
        when (val s = install) {
            is OptionInstall.Installing -> FetchBlock(model, o, s.progress)
            is OptionInstall.Failed -> FailBlock(s.error.text, if (s.error.retryable) "Retry" else null, "Retry installing ${o.name}") { model.retry(o.id) }
            is OptionInstall.NoSpace -> FailBlock("Not enough space: needs ${s.needMb} MB, ${s.freeMb} MB free.", "Check again", "Check space again for ${o.name}") { model.retry(o.id) }
            else -> {
                Text(sizeLine, style = MaterialTheme.typography.labelMedium, color = if (!o.needsInstall || model.isInstalled(o.id)) c.acc else c.text)
                model.cleanedLine(o.id)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.muted) }
            }
        }
        if (reason != null && !on) Text(reason, style = MaterialTheme.typography.labelSmall, color = c.amber)
        if (!o.live) Text("Applies after restart", style = MaterialTheme.typography.labelSmall, color = c.muted)
    }
}

fun optionDescription(model: LookStudioModel, o: LookOption, install: OptionInstall, sizeLine: String, reason: String?): String = buildString {
    append(o.name); if (o.popular) append(", popular"); append(". "); append(o.character); append(" ")
    when (install) {
        is OptionInstall.Installing -> append(install.progress.stageLine).append(install.progress.percent?.let { ", $it percent" } ?: "").append(".")
        is OptionInstall.Failed -> append(install.error.text)
        is OptionInstall.NoSpace -> append("Not enough space.")
        else -> append(sizeLine).append(".")
    }
    if (reason != null) append(" ").append(reason)
}

/** The live fetch of an option: stage line, the work bar with percent when known, MB done of total at a speed, Cancel. */
@Composable
fun FetchBlock(model: LookStudioModel, o: LookOption, p: FetchProgress) {
    val c = Ak.colors
    Column(Modifier.semantics { contentDescription = "${p.stageLine}" + (p.percent?.let { ", $it percent" } ?: "") }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(p.stageLine, style = MaterialTheme.typography.labelMedium, color = c.blue, maxLines = 2)
        WorkBar(p.fraction, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(p.transferLine ?: "", style = MaterialTheme.typography.labelSmall, color = c.muted, modifier = Modifier.weight(1f))
            TextAction("Cancel", "Cancel installing ${o.name}") { model.cancel(o.id) }
        }
    }
}

/** A failure: the failed mark, the plain-language reason, and a 48 dp action. */
@Composable
private fun FailBlock(text: String, action: String?, actionDescription: String, onAction: () -> Unit) {
    val c = Ak.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        HexStateMark(HexState.Failed, 28.dp)
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.labelSmall, color = c.red)
            if (action != null) TextAction(action, actionDescription, onAction)
        }
    }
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

/** Accent colours (Appearance): round swatches from the catalog, 48 dp each; greyed with a reason when the widget theme brings its own. */
@Composable
fun AccentRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val enabled = model.accentEnabled
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Accent colour", style = MaterialTheme.typography.titleSmall)
        LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(model.data.accents, key = { it.id }) { a ->
                val on = a.hex.equals(model.accent, true)
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .selectable(on, enabled = enabled, role = Role.RadioButton, onClick = { model.chooseAccent(a.hex) })
                        .semantics { contentDescription = "Accent ${a.name}" + if (!enabled) ", not available with these widgets" else "" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(34.dp).clip(CircleShape).background(Color(a.argb).copy(alpha = if (enabled) 1f else .35f))
                        .border(if (on) 3.dp else 1.dp, if (on) c.text else c.line, CircleShape))
                }
            }
        }
        if (!enabled) Text("This widget theme brings its own accent colour.", style = MaterialTheme.typography.bodySmall, color = c.muted)
    }
}

/** A segmented control with 48 dp segments: Touch size S/M/L, Text size and Cursor size. */
@Composable
fun Segmented(title: String, labels: List<String>, selected: Int, descriptions: List<String>, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Ak.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.selectableGroup().clip(RoundedCornerShape(14.dp)).border(1.dp, c.line, RoundedCornerShape(14.dp))) {
            labels.forEachIndexed { i, label ->
                val on = i == selected
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).background(if (on) c.accTint else c.surf2)
                        .selectable(on, role = Role.RadioButton, onClick = { onPick(i) })
                        .semantics { contentDescription = descriptions.getOrElse(i) { label } },
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) c.acc else c.text) }
            }
        }
    }
}

@Composable
fun TouchSizeRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    val all = PanelSize.values().toList()
    Segmented("Touch size", all.map { "${it.label} \u00b7 ${it.px}" }, all.indexOf(model.touch), all.map { "Touch size ${it.label}, panel ${it.px} pixels" }, { model.chooseTouch(all[it]) }, modifier)
}

@Composable
fun TextSizeRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    Segmented("Text size", listOf("Normal \u00b7 11", "Large \u00b7 13"), if (model.textSize >= 13) 1 else 0, listOf("Normal text, 11 point", "Large text, 13 point"), { model.chooseTextSize(if (it == 1) 13 else 11) }, modifier)
}

@Composable
fun CursorSizeRow(model: LookStudioModel, modifier: Modifier = Modifier) {
    Segmented("Cursor size", listOf("Normal \u00b7 32", "Large \u00b7 48"), if (model.cursorSize >= 48) 1 else 0, listOf("Normal cursor, 32 pixels", "Large cursor, 48 pixels"), { model.chooseCursorSize(if (it == 1) 48 else 32) }, modifier)
}

/** "Applies after restart" with the button, shown when a changed area only reaches apps started afterwards. */
@Composable
fun RestartBanner(model: LookStudioModel, modifier: Modifier = Modifier) {
    if (!model.restartNeeded) return
    val names = model.restartReasons().joinToString(", ")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowNotice("Applies after restart: $names. Apps that are open keep the old look until they are restarted. Restarting closes them.", warn = true)
        AkButton("Restart apps", model::restartApps, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
}

/** The rules' quiet notes and the soft hint of the current area. */
@Composable
fun NotesStrip(model: LookStudioModel, area: LookArea, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (n in model.notes) FlowNotice(n.reason)
        model.hint(area)?.let { FlowNotice(it) }
    }
}

/**
 * Done, step two: the options that were fetched only to look at them. Each has a "Keep for later" switch, off by default (they are removed and
 * the space returns). Shows what that frees.
 */
@Composable
fun KeepReview(model: LookStudioModel, onFinish: () -> Unit, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val items = model.previewedUnused()
    AkCard(modifier.fillMaxWidth()) {
        Text("Keep what you only tried?", style = MaterialTheme.typography.titleMedium)
        Text("You fetched these to look at them, but did not choose them. They are removed to free the space, unless you keep them for later.", style = MaterialTheme.typography.bodySmall, color = c.muted)
        for (item in items) {
            val on = item.optionId in model.keep
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = { _ -> model.toggleKeep(item.optionId) })
                    .semantics { contentDescription = "Keep ${item.name} for later, ${item.diskMb} megabytes. ${if (on) "On" else "Off"}" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, color = c.text)
                    Text(if (on) "Kept, ${item.diskMb} MB on disk" else "Removed, frees ${item.diskMb} MB", style = MaterialTheme.typography.bodySmall, color = if (on) c.muted else c.acc)
                }
                Text("Keep for later", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Switch(on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = c.acc, checkedThumbColor = c.accInk))
            }
        }
        Text("Frees ${model.freedMb()} MB" + if (model.keptMb() > 0) ", keeps ${model.keptMb()} MB" else "", style = MaterialTheme.typography.labelLarge, color = c.text)
        AkButton("Finish", onFinish, Modifier.fillMaxWidth())
        AkButton("Back to the options", model::backFromReview, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
}
