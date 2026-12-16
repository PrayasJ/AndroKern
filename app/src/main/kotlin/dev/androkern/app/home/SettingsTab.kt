package dev.androkern.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.BuildInfo
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.installer.Report

@Composable
fun SettingsTab(report: Report, onShareReport: () -> Unit, layout: dev.androkern.installer.Layout? = null) {
    val c = Ak.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        AppearanceCard()
        if (layout != null) DesktopSettingsCard(layout)
        if (layout != null) FilesCard(layout)
        if (layout != null) UpdatesCard(layout)
        if (layout != null) dev.androkern.app.migrate.MigrateCard(layout)
        KeepRunningCard()
        AkCard {
            Text("Report", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Diagnostics for a bug report. Nothing is sent automatically; you choose where it goes.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
            AkButton("Share report", onShareReport, Modifier.fillMaxWidth(), BtnKind.Tonal)
        }
        ReportView("Doctor", report)
        AkCard {
            Text("About", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row { Text("Version", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text("${BuildInfo.versionName} (${BuildInfo.versionCode})", color = c.text, fontFamily = MonoFamily, fontSize = 13.sp) }
            Text("Debian in a proot on your device. No account, no telemetry. Licensed GPL-3.0.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
            OpenSourceLicenses()
        }
    }
}
