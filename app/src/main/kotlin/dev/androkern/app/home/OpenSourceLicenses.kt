// SPDX-License-Identifier: GPL-3.0-or-later
package dev.androkern.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.installer.LicenseData

/** "Open source licenses" button for the About card; opens a full-screen list fed by assets/open_source_licenses.txt. */
@Composable
fun OpenSourceLicenses() {
    var open by remember { mutableStateOf(false) }
    AkButton("Open source licenses", { open = true }, Modifier.fillMaxWidth(), BtnKind.Tonal)
    if (open) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) { LicensesScreen { open = false } }
}

@Composable
private fun LicensesScreen(onClose: () -> Unit) {
    val c = Ak.colors
    val context = LocalContext.current
    val data = remember { runCatching { LicenseData.parse(context.assets.open("open_source_licenses.txt").bufferedReader().use { it.readText() }) }.getOrNull() }
    var text by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = c.bg) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Open source licenses", color = c.text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            AkButton(if (text == null) "Close" else "Back to the list", { if (text == null) onClose() else text = null }, Modifier.fillMaxWidth(), BtnKind.Tonal)
            if (data == null) Text("The license list is missing from this build.", color = c.muted, fontSize = 14.sp)
            else if (text != null) LazyColumn { items(text!!.lines()) { Text(it, color = c.text, fontFamily = MonoFamily, fontSize = 11.sp) } }
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item { Text("AndroKern is GPL-3.0-or-later. No telemetry; these are the components it includes or downloads.", color = c.muted, fontSize = 13.sp) }
                item { AkButton("AndroKern: GNU GPL 3.0 text", { text = data.texts["GPL-3.0-or-later"] ?: "" }, Modifier.fillMaxWidth(), BtnKind.Tonal) }
                item { AkButton("Where to get the source (GPL/LGPL parts)", { text = data.sourceOffer }, Modifier.fillMaxWidth(), BtnKind.Tonal) }
                for (g in data.groups) {
                    item { Text(g, color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp)) }
                    items(data.entries.filter { it.group == g }) { e ->
                        Column {
                            Text("${e.name} ${e.version}", color = c.text, fontSize = 13.sp)
                            Text(e.license + if (e.holders.isNotBlank()) "  -  ${e.holders}" else "", color = c.muted, fontSize = 12.sp)
                        }
                    }
                }
                item { Text("License texts", color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp)) }
                items(data.texts.keys.toList()) { id -> AkButton(id, { text = data.texts[id] ?: "" }, Modifier.fillMaxWidth(), BtnKind.Tonal) }
            }
        }
    }
}
