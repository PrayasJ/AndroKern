package dev.androkern.app.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.MonoFamily

/**
 * Tab strip above the terminal (design: PhoneTerminalUI, TabletTerminalUI). The strip sits on the deep surface; the active
 * tab takes the terminal's own color with rounded top corners so it reads as one piece with the screen below. Every
 * target is at least 48 dp.
 */
@Composable
fun TabBar(tabs: List<Tab>, selectedId: Int, onSelect: (Tab) -> Unit, onClose: (Tab) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
    val c = Ak.colors
    // Tablet design: a quiet note at the right end of the strip while a physical keyboard is attached.
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val keyboardNote = cfg.screenWidthDp >= 600 && hardwareKeyboardAttached(cfg.keyboard, cfg.hardKeyboardHidden)
    Row(modifier.fillMaxWidth().background(c.deep).padding(end = 12.dp), verticalAlignment = Alignment.Bottom) {
    Row(
        Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom,
    ) {
        for (t in tabs) {
            val sel = t.id == selectedId
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                    .background(if (sel) c.term else androidx.compose.ui.graphics.Color.Transparent)
                    .semantics { role = Role.Tab; selected = sel; contentDescription = "Terminal ${t.title}" }
                    .clickable { onSelect(t) }.padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t.title, color = if (sel) c.text else c.muted, fontFamily = MonoFamily, fontSize = 13.sp)
                Box(
                    Modifier.heightIn(min = 48.dp).widthIn(min = 44.dp)
                        .semantics { role = Role.Button; contentDescription = "Close ${t.title}" }.clickable { onClose(t) },
                    contentAlignment = Alignment.Center,
                ) { Text("\u00D7", color = c.muted, fontSize = 18.sp) }
            }
        }
        Box(
            Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { role = Role.Button; contentDescription = "New terminal" }.clickable { onNew() },
            contentAlignment = Alignment.Center,
        ) { Text("+", color = c.muted, fontSize = 20.sp) }
    }
    if (keyboardNote) Box(Modifier.heightIn(min = 48.dp).padding(start = 8.dp), contentAlignment = Alignment.Center) {
        Text("Hardware keyboard connected", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp)
    }
    }
}

/** True when a physical keyboard is present and not folded away (`Configuration.keyboard` / `hardKeyboardHidden`). */
fun hardwareKeyboardAttached(keyboard: Int, hardKeyboardHidden: Int): Boolean =
    keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS && hardKeyboardHidden != android.content.res.Configuration.HARDKEYBOARDHIDDEN_YES
