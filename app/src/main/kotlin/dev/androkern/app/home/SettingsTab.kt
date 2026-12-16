package dev.androkern.app.home

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.BuildInfo
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.LocalThemeController
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.installer.Layout
import dev.androkern.installer.Migrations
import dev.androkern.installer.Report
import dev.androkern.installer.Status

/**
 * Settings (boards PhoneSettings, TabletSettings, PhoneSettingsTheme): Appearance first, then one row per area with a one-line
 * summary. A phone shows the rows and opens a page (back returns to the rows); a roomy screen shows the rows on the left and
 * the page on the right. [layout] is null only in previews.
 */
@Composable
fun SettingsTab(
    report: Report, onShareReport: () -> Unit, layout: Layout? = null,
    debianVersion: String = "13", roomy: Boolean = false,
) {
    val c = Ak.colors
    val theme = LocalThemeController.current.setting
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val cats = SettingsCategory.values().filter { layout != null || it !in needsLayout }
    val current = cats.firstOrNull { it.name == picked } ?: if (roomy) cats.first() else null
    val page: @Composable () -> Unit = { current?.let { SettingsPage(it, report, onShareReport, layout, debianVersion) { picked = SettingsCategory.Report.name } } }
    val list: @Composable () -> Unit = {
        Column(Modifier.clip(RoundedCornerShape(18.dp)).background(c.surf).border(1.dp, c.line, RoundedCornerShape(18.dp))) {
            cats.forEachIndexed { i, cat ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(c.line))
                SettingsRow(cat, settingsSubtitle(cat, theme, report, BuildInfo.versionName), selected = roomy && cat == current, report = report) { picked = cat.name }
            }
        }
    }
    // On a phone, back from a page returns to the list; the shell's own back handler (to Home) takes over from there.
    BackHandler(enabled = !roomy && current != null) { picked = null }
    if (roomy) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.width(280.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Settings", color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            list()
        }
        Column(Modifier.weight(1f)) { page() }
    } else if (current == null) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        list()
    } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Back to settings") { picked = null }.padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Chevron(c.muted, left = true)
            Text("Settings", color = c.muted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        page()
    }
}

/** Areas that read the data folder; a preview with no layout leaves them out. */
private val needsLayout = setOf(SettingsCategory.Desktop, SettingsCategory.Files, SettingsCategory.Updates, SettingsCategory.Transfer)

@Composable
private fun SettingsPage(cat: SettingsCategory, report: Report, onShareReport: () -> Unit, layout: Layout?, debianVersion: String, onReport: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (cat) {
            SettingsCategory.Appearance -> { AppearanceCard(); dev.androkern.app.setup.look.LookStudioEntryCard() }
            SettingsCategory.Desktop -> layout?.let { DesktopSettingsCard(it); dev.androkern.app.setup.look.LookStudioEntryCard() }
            SettingsCategory.Files -> layout?.let { FilesCard(it) }
            SettingsCategory.Updates -> layout?.let { UpdatesCard(it) }
            SettingsCategory.Transfer -> layout?.let { dev.androkern.app.migrate.MigrateCard(it) }
            SettingsCategory.KeepRunning -> KeepRunningCard()
            SettingsCategory.Report -> ReportPage(onShareReport)
            SettingsCategory.Doctor -> DoctorPage(report)
            SettingsCategory.About -> AboutPage(debianVersion, onReport)
        }
    }
}

/** One row of the settings list: title, grey summary, chevron. The Doctor row also carries a pill when something needs a look. */
@Composable
private fun SettingsRow(cat: SettingsCategory, subtitle: String, selected: Boolean, report: Report, onClick: () -> Unit) {
    val c = Ak.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).background(if (selected) c.surf2 else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "Open ${cat.title}", onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(cat.title, color = if (selected) c.acc else c.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
            Text(subtitle, color = c.muted, fontSize = 13.sp, maxLines = 2)
        }
        if (cat == SettingsCategory.Doctor && report.worst != Status.OK) Pill(if (report.worst == Status.WARN) "Check" else "Problem", if (report.worst == Status.WARN) PillKind.Warn else PillKind.Bad)
        if (!selected) Chevron(c.muted)
    }
}

@Composable
private fun Chevron(color: Color, left: Boolean = false) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 20f
        val p = Path().apply { if (left) { moveTo(13 * u, 4 * u); lineTo(7 * u, 10 * u); lineTo(13 * u, 16 * u) } else { moveTo(7 * u, 4 * u); lineTo(13 * u, 10 * u); lineTo(7 * u, 16 * u) } }
        drawPath(p, color, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Board 03 "Report a problem": what is shared and what is not, then the share button. */
@Composable
private fun ReportPage(onShareReport: () -> Unit) {
    val c = Ak.colors
    AkCard {
        Text("Report a problem", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("This report is made on your device and is shared only if you send it. Secrets are removed first.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        Text("Included", color = c.acc, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text("Versions, checks, recent log lines", color = c.muted, fontSize = 13.sp)
        Text("Not included", color = c.red, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text("Passwords, tokens, file names, contents", color = c.muted, fontSize = 13.sp)
        AkButton("Share report", onShareReport, Modifier.fillMaxWidth())
    }
}

/** Board 03 "Doctor": the verdict first, then the checks. */
@Composable
private fun DoctorPage(report: Report) {
    val c = Ak.colors
    val (label, kind) = healthPill(report)
    AkCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Doctor", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(doctorSummary(report), color = c.muted, fontSize = 14.sp)
            }
            Pill(label, kind)
        }
    }
    ReportView("Checks", report)
}

/** Board 01 "About" and 04 "Systems": project, source link, licences, report link, privacy line, and the systems list. */
@Composable
private fun AboutPage(debianVersion: String, onReport: () -> Unit) {
    val c = Ak.colors
    val ctx = LocalContext.current
    AkCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            HexMark(48.dp)
            Column {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = c.text)) { append("Andro") }
                    withStyle(SpanStyle(color = c.acc)) { append("Kern") }
                }, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${BuildInfo.versionName} · data version ${Migrations.CURRENT_SCHEMA}", color = c.muted, fontFamily = MonoFamily, fontSize = 13.sp)
            }
        }
        Text(PRIVACY_LINE, color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        AboutLink("Source code", SOURCE_LABEL) {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        AboutLink("Report a problem", "Share a log made on this device", onReport)
        OpenSourceLicenses()
    }
    AkCard {
        Text("Systems", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("More Linux systems are planned. Each one installs next to Debian and keeps its own files.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        for (s in systemsList(debianVersion)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(if (s.installed) c.accTint else c.surf2), contentAlignment = Alignment.Center) {
                    Text(s.letter, color = if (s.installed) c.acc else c.muted, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text(s.name, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(s.detail, color = c.muted, fontSize = 13.sp)
                }
                if (s.installed) Pill("Installed") else Pill("Later", PillKind.Neutral)
            }
        }
    }
}

@Composable
internal fun AboutLink(title: String, detail: String, onClick: () -> Unit) {
    val c = Ak.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(c.surf2).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(detail, color = c.muted, fontSize = 13.sp, maxLines = 1)
        }
        Chevron(c.muted)
    }
}
