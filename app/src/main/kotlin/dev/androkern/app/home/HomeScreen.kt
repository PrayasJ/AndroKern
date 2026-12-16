package dev.androkern.app.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.desktop.DesktopControls
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.setup.AddonController
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.terminal.GuestAccount
import dev.androkern.app.terminal.Tab
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.installer.Layout
import dev.androkern.installer.Report
import dev.androkern.installer.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun healthPill(report: Report): Pair<String, PillKind> = when (report.worst) {
    Status.OK -> "Healthy" to PillKind.Good
    Status.WARN -> "Warnings" to PillKind.Warn
    Status.FAIL -> "Problem" to PillKind.Bad
}

/** Board 03: header, running sessions, terminal, desktop add-on, storage. [wide] puts Terminal and Desktop side by side. */
@Composable
fun HomeScreen(
    account: GuestAccount, debianVersion: String, report: Report, tabs: List<Tab>, addon: AddonController, layout: Layout, wide: Boolean,
    onOpenTerminal: () -> Unit, onOpenTab: (Tab) -> Unit, onOpenSessions: () -> Unit,
    desktop: DesktopControls = DesktopControls(),
    onBackup: () -> Unit = {},
    roomy: Boolean = wide,
) {
    val c = Ak.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HexMark(40.dp)
            Column(Modifier.weight(1f)) {
                Text("Debian $debianVersion", color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 1)
                Text("${account.user} · ${account.shell}", color = c.muted, fontFamily = MonoFamily, fontSize = 13.sp, maxLines = 1)
            }
            val (label, kind) = healthPill(report)
            Pill(label, kind)
        }
        if (roomy) {
            // Tablet boards: the promise under the title and the doctor's verdict as a line, not just a pill.
            Text("Everything runs on this device. No account, no telemetry.", color = c.muted, fontSize = 14.sp)
            Text(doctorHeadline(report), color = if (report.worst == Status.OK) c.acc else if (report.worst == Status.WARN) c.amber else c.red, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        if (tabs.isNotEmpty()) SessionsSummary(tabs, account, onOpenTab, onOpenSessions)
        if (desktop.active) DesktopRunningCard(desktop)
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.weight(1f)) { TerminalCard(account, onOpenTerminal) }
            Box(Modifier.weight(1f)) { DesktopCard(addon, desktop) }
        } else {
            TerminalCard(account, onOpenTerminal)
            DesktopCard(addon, desktop)
        }
        StorageCard(layout, account.user, debianVersion, roomy, onBackup)
    }
}

@Composable
private fun SessionsSummary(tabs: List<Tab>, account: GuestAccount, onOpenTab: (Tab) -> Unit, onOpenSessions: () -> Unit) {
    val c = Ak.colors
    val n = tabs.size
    val title = "$n ${if (n == 1) "session" else "sessions"} running"
    AkCard(Modifier.clickable(role = Role.Button, onClickLabel = "Show sessions") { if (n == 1) onOpenTab(tabs.first()) else onOpenSessions() }.semantics { contentDescription = title }) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(c.acc))
            Column(Modifier.weight(1f)) {
                Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("${account.user}@debian · ${tabs.last().title}", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, maxLines = 1)
            }
            Canvas(Modifier.size(20.dp)) {
                val u = size.width / 20f
                drawPath(Path().apply { moveTo(7 * u, 4 * u); lineTo(13 * u, 10 * u); lineTo(7 * u, 16 * u) }, c.muted, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** Shown on the home screen while the desktop starts or runs; tapping it opens the desktop. */
@Composable
private fun DesktopRunningCard(desktop: DesktopControls) {
    val c = Ak.colors
    val running = desktop.state is DesktopState.Running
    val title = if (running) "Desktop running" else "Desktop starting"
    AkCard(Modifier.clickable(role = Role.Button, onClickLabel = "Open desktop") { desktop.onOpen() }.semantics { contentDescription = title }) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (running) c.acc else c.amber))
            Column(Modifier.weight(1f)) {
                Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("Desktop", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CardHeader(title: String, status: String, statusColor: Color, icon: @Composable () -> Unit) {
    val c = Ak.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(c.surf2), contentAlignment = Alignment.Center) { icon() }
        Text(title, color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        Text(status, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.8.sp)
    }
}

@Composable
private fun TerminalCard(account: GuestAccount, onOpen: () -> Unit) {
    val c = Ak.colors
    AkCard(Modifier.fillMaxWidth()) {
        CardHeader("Terminal", "READY", c.acc) { NavIcon(Dest.Sessions, c.acc) }
        Text("${account.shell} in your own Debian. Tabs, hardware keyboard, nothing leaves the device.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        AkButton("Open terminal", onOpen, Modifier.fillMaxWidth())
    }
}

/** Dashed while not installed. The existing add-on card (install, progress, remove) lives inside. */
@Composable
private fun DesktopCard(addon: AddonController, desktop: DesktopControls) {
    val c = Ak.colors
    val a = addon.addon
    AkCard(Modifier.fillMaxWidth(), dashed = !addon.installed) {
        CardHeader("Desktop", if (addon.installed) "INSTALLED" else "NOT INSTALLED", if (addon.installed) c.acc else c.amber) {
            Canvas(Modifier.size(22.dp)) {
                val u = size.width / 22f
                drawRoundRect(c.muted, Offset(2 * u, 3 * u), Size(18 * u, 12 * u), CornerRadius(2 * u), style = Stroke(2f * u))
                drawLine(c.muted, Offset(8 * u, 19 * u), Offset(14 * u, 19 * u), 2f * u, StrokeCap.Round)
            }
        }
        // The main action first; the add-on's management (update, GPU, remove) below it.
        if (addon.installed && desktop.available) {
            if (desktop.active) AkButton("Stop desktop", desktop.onStop, Modifier.fillMaxWidth(), BtnKind.Danger)
            else AkButton("Open desktop", desktop.onOpen, Modifier.fillMaxWidth())
            (desktop.state as? DesktopState.Failed)?.let { Text(it.message, color = c.red, fontSize = 13.sp) }
        }
        dev.androkern.app.setup.AddonCard(addon, embedded = true, desktopReady = desktop.available)
    }
}

private fun dirBytes(f: File): Long = if (!f.exists()) 0 else f.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }.sumOf { if (it.isFile) it.length() else 0L }

@Composable
private fun StorageCard(layout: Layout, user: String, debianVersion: String, roomy: Boolean, onBackup: () -> Unit) {
    val c = Ak.colors
    val sizes by produceState<Triple<Long, Long, Long>?>(null, layout) {
        value = withContext(Dispatchers.IO) { Triple(dirBytes(layout.runtimeRoot), dirBytes(layout.rootfs), dirBytes(layout.home)) }
    }
    val free = layout.root.usableSpace
    AkCard(Modifier.fillMaxWidth()) {
        val total = sizes?.let { it.first + it.second + it.third }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (roomy) "Storage layers" else "Storage", color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
            Text(total?.let { humanSize(it) } ?: "\u2026", color = c.text, fontFamily = MonoFamily, fontSize = 14.sp)
        }
        if (roomy) Text("An app update replaces only the first layer.", color = c.muted, fontSize = 13.sp)
        Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.line).semantics { contentDescription = "Storage used by AndroKern" }) {
            val s = sizes
            if (s != null && total != null && total > 0) {
                var x = 0f
                for ((v, col) in listOf(s.first to c.blue, s.second to c.amber, s.third to c.acc)) {
                    val w = size.width * v / total
                    if (w > 0) drawRect(col, Offset(x, 0f), Size(w, size.height))
                    x += w
                }
            }
        }
        sizes?.let { s ->
            val cols = listOf(c.blue, c.amber, c.acc)
            if (roomy) {
                // Board "Storage layers": name, what it holds, size, and whether an update touches it.
                storageLayers(user, debianVersion, s.first, s.second, s.third).forEachIndexed { i, l ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(cols[i]))
                        Column(Modifier.weight(1f)) {
                            Text(l.name, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(l.what, color = c.muted, fontSize = 13.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(humanSize(l.bytes), color = c.text, fontFamily = MonoFamily, fontSize = 14.sp)
                            Text(l.note, color = if (l.kept) c.acc else c.muted, fontSize = 12.sp)
                        }
                    }
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for ((label, v, col) in listOf(Triple("Runtime", s.first, c.blue), Triple("System", s.second, c.amber), Triple("Your files", s.third, c.acc))) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(col))
                        Text("$label ${humanSize(v)}", color = c.muted, fontSize = 13.sp)
                    }
                }
            }
            Text("${humanSize(free)} free on this device", color = c.muted, fontSize = 13.sp)
        }
        if (roomy) {
            Text("Back up your files before anything risky.", color = c.muted, fontSize = 13.sp)
            AkButton("Back up now", onBackup, Modifier.fillMaxWidth(), BtnKind.Tonal)
        }
    }
}
