package dev.androkern.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** Every open terminal session: tap to open, Close to end it. Sessions keep running when the app is in the background. */
@Composable
fun SessionsTab(tabs: List<Tab>, account: GuestAccount, onOpen: (Tab) -> Unit, onClose: (Tab) -> Unit, onNew: () -> Unit, desktop: DesktopControls = DesktopControls()) {
    val c = Ak.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sessions", color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        if (tabs.isEmpty() && !desktop.active) {
            AkCard(dashed = true) {
                Text("No sessions running", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("Start one to get a shell in your Debian.", color = c.muted, fontSize = 14.sp)
            }
        }
        if (desktop.active) AkCard {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open desktop") { desktop.onOpen() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (desktop.state is DesktopState.Running) c.acc else c.amber))
                Column(Modifier.weight(1f)) {
                    Text("Desktop", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                    Text(if (desktop.state is DesktopState.Running) "running" else "starting", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, maxLines = 1)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AkButton("Open", desktop.onOpen, Modifier.weight(1f), BtnKind.Tonal)
                AkButton("Stop", desktop.onStop, Modifier.weight(1f), BtnKind.Danger)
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
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AkButton("Open", { onOpen(t) }, Modifier.weight(1f), BtnKind.Tonal)
                    AkButton("Close", { onClose(t) }, Modifier.weight(1f), BtnKind.Danger)
                }
            }
        }
        AkButton("New session", onNew, Modifier.fillMaxWidth())
    }
}
