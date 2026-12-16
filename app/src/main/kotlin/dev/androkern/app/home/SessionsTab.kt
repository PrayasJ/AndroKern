package dev.androkern.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.desktop.DesktopControls
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.terminal.GuestAccount
import dev.androkern.app.terminal.Tab
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import kotlinx.coroutines.delay

/**
 * Every open terminal session (boards PhoneSessions, TabletSessions): a header with New (and Stop all on a wide screen), a card per
 * session with a Running pill and the last lines of its screen, the desktop, and Stop all at the foot on a phone.
 * Tap a card to open it, Close to end it. Sessions keep running when the app is in the background.
 */
@Composable
fun SessionsTab(
    tabs: List<Tab>, account: GuestAccount, onOpen: (Tab) -> Unit, onClose: (Tab) -> Unit, onNew: () -> Unit,
    desktop: DesktopControls = DesktopControls(), roomy: Boolean = false,
) {
    val c = Ak.colors
    val anything = tabs.isNotEmpty() || desktop.active
    val stopAll = { tabs.toList().forEach(onClose); if (desktop.active) desktop.onStop() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sessions", color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.weight(1f))
            if (roomy && anything) AkButton("Stop all", stopAll, Modifier.width(120.dp), BtnKind.Danger)
            AkButton(newSessionLabel(roomy), onNew, Modifier.width(if (roomy) 180.dp else 104.dp))
        }
        if (!anything) {
            AkCard(dashed = true) {
                Text("No sessions running", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("Start one to get a shell in your Debian.", color = c.muted, fontSize = 14.sp)
            }
        }
        for (t in tabs) {
            AkCard {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open ${t.title}") { onOpen(t) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(c.acc))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                        Text("${account.user}@debian", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, maxLines = 1)
                    }
                    Pill("Running")
                }
                Preview(t)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AkButton("Open", { onOpen(t) }, Modifier.weight(1f), BtnKind.Tonal)
                    AkButton("Close", { onClose(t) }, Modifier.weight(1f), BtnKind.Danger)
                }
            }
        }
        if (desktop.active) AkCard {
            val running = desktop.state is DesktopState.Running
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open desktop") { desktop.onOpen() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (running) c.acc else c.amber))
                Column(Modifier.weight(1f)) {
                    Text("Desktop", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                    Text("XFCE", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, maxLines = 1)
                }
                if (running) Pill("Running") else Pill("Starting", PillKind.Warn)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AkButton("Open", desktop.onOpen, Modifier.weight(1f), BtnKind.Tonal)
                AkButton("Stop", desktop.onStop, Modifier.weight(1f), BtnKind.Danger)
            }
        }
        if (!roomy && anything) AkButton("Stop all sessions", stopAll, Modifier.fillMaxWidth(), BtnKind.Danger)
        if (roomy) Text("Sessions keep running when you leave the app. Android shows one notification for all of them.", color = c.muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The last lines on the tab's screen in a dark mono box, like the board's "❯ make -j8". Read every few seconds; a failure just hides it. */
@Composable
private fun Preview(t: Tab) {
    val c = Ak.colors
    val lines by produceState(emptyList<String>(), t) {
        while (true) {
            value = runCatching { transcriptPreview(t.session.emulator?.screen?.transcriptText) }.getOrDefault(emptyList())
            delay(3000)
        }
    }
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.term).padding(horizontal = 12.dp, vertical = 8.dp)) {
        for (l in lines) Text(l, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, maxLines = 1)
    }
}
