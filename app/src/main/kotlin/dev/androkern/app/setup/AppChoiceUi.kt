package dev.androkern.app.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.Ak
import dev.androkern.installer.catalog.App
import dev.androkern.installer.catalog.AppGroup

/**
 * The two choices of the desktop add-on: a web browser (None / Firefox / Google Chrome / Both) and a code editor (None / VS Code /
 * Zed / Cursor). Options come from the catalog. [onChange] receives the whole new set of app ids, with the other group untouched.
 * Used both where the desktop is set up and in the installed card (Settings > Desktop) to add or remove apps later.
 */
@Composable
internal fun AppChoicePicker(apps: List<App>, selected: Set<String>, onChange: (Set<String>) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (group in listOf(AppGroup.BROWSER, AppGroup.EDITOR)) {
            val ids = AppChoices.groupIds(apps, group)
            if (ids.isEmpty()) continue
            val options = AppChoices.options(apps, group)
            val current = AppChoices.indexOf(options, ids, selected)
            Text(group.label, style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEachIndexed { i, o -> ChoiceRow(o, i == current, enabled) { onChange(AppChoices.withChoice(selected, ids, o)) } }
            }
        }
    }
}

@Composable
private fun ChoiceRow(option: ChoiceOption, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val c = Ak.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (selected) c.accTint else c.surf2)
            .border(BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.acc else c.line), shape)
            .selectable(selected, enabled = enabled, onClick = onSelect, role = Role.RadioButton).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null, enabled = enabled, colors = RadioButtonDefaults.colors(selectedColor = c.acc, unselectedColor = c.muted))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(option.label, style = MaterialTheme.typography.titleSmall, color = if (enabled) c.text else c.muted)
            if (option.detail != null) Text(option.detail, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}
