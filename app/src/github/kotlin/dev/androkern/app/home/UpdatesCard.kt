package dev.androkern.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.BuildInfo
import dev.androkern.app.setup.InfoNote
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.update.UpdateController
import dev.androkern.installer.Layout
import dev.androkern.installer.update.Channel
import dev.androkern.installer.update.UpdateMode
import dev.androkern.installer.update.UpdateState
import java.text.DateFormat
import java.util.Date

/** Settings > Updates (github flavor): version, source, channel, check now, changelog and the one-tap install. */
@Composable
fun UpdatesCard(layout: Layout) {
    val c = Ak.colors
    val ctx = LocalContext.current
    val ctl = remember(layout) { UpdateController.get(ctx, layout) }
    LaunchedEffect(ctl) { ctl.checkIfDue() }
    val busy = ctl.busy()
    val st = ctl.state

    AkCard {
        Text("Updates", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Row(Modifier.fillMaxWidth()) { Text("Installed", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text("${BuildInfo.versionName} (${BuildInfo.versionCode})", color = c.text, fontFamily = MonoFamily, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth()) { Text("Source", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(ctl.source?.display ?: "not configured", color = c.text, fontFamily = MonoFamily, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth()) { Text("Last checked", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(if (ctl.lastCheckedMs > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ctl.lastCheckedMs)) else "never", color = c.text, fontSize = 13.sp) }

        when (st) {
            UpdateState.Idle -> {}
            UpdateState.Checking -> { Text("Checking…", color = c.text, fontSize = 14.sp); AkBar(null) }
            UpdateState.UpToDate -> Text("You have the latest version.", color = c.text, fontSize = 14.sp)
            is UpdateState.Available -> Release(st.manifest.versionName, st.manifest.versionCode, st.manifest.changelog)
            is UpdateState.Downloading -> {
                Text("Downloading ${st.manifest.versionName}…", color = c.text, fontSize = 14.sp)
                AkBar(if (st.total > 0) st.done.toFloat() / st.total else null)
                AkButton("Cancel", ctl::cancel, Modifier.fillMaxWidth(), BtnKind.Outline)
            }
            is UpdateState.Verifying -> { Text("Verifying checksum and signature…", color = c.text, fontSize = 14.sp); AkBar(null) }
            is UpdateState.Ready -> Release(st.manifest.versionName, st.manifest.versionCode, st.manifest.changelog)
            is UpdateState.Installing -> Text("Installing ${st.manifest.versionName}… Android may ask you to confirm.", color = c.text, fontSize = 14.sp)
            is UpdateState.Failed -> InfoNote(st.reason.message + if (st.detail.isNotBlank()) "\n${st.detail}" else "", error = true)
        }
        if (busy) InfoNote("An install, migration or backup is running. Updates wait until it has finished.")

        val m = when (st) { is UpdateState.Available -> st.manifest; is UpdateState.Failed -> st.manifest; else -> null }
        if (m != null) AkButton("Download ${m.versionName}", { ctl.download(m) }, Modifier.fillMaxWidth(), enabled = !busy)
        if (st is UpdateState.Ready) AkButton("Install ${st.manifest.versionName}", { if (!ctl.install()) ctx.startActivity(ctl.unknownAppsIntent()) }, Modifier.fillMaxWidth(), enabled = !busy)
        if (st is UpdateState.Failed || st is UpdateState.UpToDate) AkButton("OK", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Tonal)
        if (st !is UpdateState.Checking && st !is UpdateState.Downloading && st !is UpdateState.Verifying && st !is UpdateState.Installing)
            AkButton("Check now", ctl::checkNow, Modifier.fillMaxWidth(), BtnKind.Tonal, enabled = ctl.source != null)

        Text("Automatic checks", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, m2) in listOf("Off" to UpdateMode.OFF, "Notify" to UpdateMode.NOTIFY, "Auto-download" to UpdateMode.AUTO_DOWNLOAD))
                AkButton(label, { ctl.chooseMode(m2) }, Modifier.weight(1f), if (ctl.mode == m2) BtnKind.Primary else BtnKind.Outline)
        }
        Text("Channel", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, ch) in listOf("Stable" to Channel.STABLE, "Beta" to Channel.BETA))
                AkButton(label, { ctl.chooseChannel(ch) }, Modifier.weight(1f), if (ctl.channel == ch) BtnKind.Primary else BtnKind.Outline)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Allow downloads on mobile data", color = c.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(ctl.allowMetered, ctl::chooseAllowMetered)
        }
        Text("The only network request is a query to the GitHub releases of this project (and, when you update, downloading the release file). " +
            "Nothing else is sent: no account, no identifiers, no telemetry. Checks run at most every few hours; the download is verified against a checksum " +
            "and the app's own signing key before Android is asked to install it.", color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun Release(name: String, code: Long, changelog: String) {
    val c = Ak.colors
    Text("Version $name ($code) is available", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    if (changelog.isNotBlank()) Text(changelog, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp, maxLines = 12)
}
