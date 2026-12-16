package dev.androkern.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** One button of a [StateCard]. */
class StateAction(val label: String, val onClick: () -> Unit, val kind: BtnKind = BtnKind.Tonal)

/**
 * The design's "errors and special states" layout (PhoneStates, TabletStates): a hexagon in its state, a title, what happened
 * and what is safe, then the actions. Stacked on phones, side by side on a wide screen (>= 600 dp).
 */
@Composable
fun StateCard(state: HexState, title: String, body: String, actions: List<StateAction>, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    val c = Ak.colors
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    Column(modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HexStateMark(state, 72.dp)
        Text(title, style = MaterialTheme.typography.headlineSmall, color = c.text, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = c.muted, textAlign = TextAlign.Center)
        extra?.invoke()
        if (wide && actions.size in 2..3) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (a in actions) AkButton(a.label, a.onClick, Modifier.weight(1f), a.kind)
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (a in actions) AkButton(a.label, a.onClick, Modifier.fillMaxWidth(), a.kind)
            }
        }
    }
}
