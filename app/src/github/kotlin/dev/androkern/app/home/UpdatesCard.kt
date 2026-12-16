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
import android.content.Intent
import android.net.Uri
import dev.androkern.app.ui.FlowNotice
import dev.androkern.app.ui.MonoBox
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.SectionLabel
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StatusHead
import dev.androkern.app.ui.HexLoopVariant
import dev.androkern.app.ui.WorkBar
import dev.androkern.app.update.UpdateText
import dev.androkern.installer.update.ReleaseManifest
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Updates", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Pill(ctl.channel.id, PillKind.Neutral)
        }
        Row(Modifier.fillMaxWidth()) { Text("Installed", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text("${BuildInfo.versionName} (${BuildInfo.versionCode})", color = c.text, fontFamily = MonoFamily, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth()) { Text("Source", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(ctl.source?.display ?: "not configured", color = c.text, fontFamily = MonoFamily, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth()) { Text("Last checked", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(if (ctl.lastCheckedMs > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ctl.lastCheckedMs)) else "never", color = c.text, fontSize = 13.sp) }

        val failure = (st as? UpdateState.Failed)?.let { UpdateText.failure(it.reason, it.detail) }
        when (st) {
            UpdateState.Idle -> {}
            UpdateState.Checking -> { Text("Checking\u2026", color = c.text, fontSize = 14.sp); WorkBar(null, variant = HexLoopVariant.Chase) }
            UpdateState.UpToDate -> StatusHead("You have the latest version.", "Up to date")
            is UpdateState.Available -> Release(st.manifest)
            is UpdateState.Downloading -> { Checking("Checking the update", "Never installed until it passes every check"); WorkBar(if (st.total > 0) st.done.toFloat() / st.total else null); Stages(st) }
            is UpdateState.Verifying -> { Checking("Checking the update", "Never installed until it passes every check"); WorkBar(null, variant = HexLoopVariant.Chase); Stages(st) }
            is UpdateState.Ready -> { Release(st.manifest, showSize = false); Stages(st) }
            is UpdateState.Installing -> { Checking("Installing ${st.manifest.versionName}", "Android may ask you to confirm."); Stages(st) }
            is UpdateState.Failed -> if (failure != null) {
                StatusHead(failure.title, when (failure.kind) { UpdateText.Kind.Waiting -> "Paused"; UpdateText.Kind.Problem -> "Problem"; else -> "Rejected" }, if (failure.kind == UpdateText.Kind.Waiting) PillKind.Warn else PillKind.Bad)
                FlowNotice(failure.body, error = failure.kind != UpdateText.Kind.Waiting)
                failure.mono?.let { MonoBox(it) }
            }
        }
        if (busy) FlowNotice("An install, migration or backup is running. Updates wait until it has finished.")

        val m = when (st) { is UpdateState.Available -> st.manifest; is UpdateState.Failed -> st.manifest; else -> null }
        val kind = failure?.kind
        if (st is UpdateState.Available) {
            AkButton("Download ${UpdateText.size(st.manifest.apkSize)}", { ctl.download(st.manifest) }, Modifier.fillMaxWidth(), enabled = !busy)
            AkButton("Later", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Tonal)
        }
        if (st is UpdateState.Downloading) AkButton("Cancel", ctl::cancel, Modifier.fillMaxWidth(), BtnKind.Outline)
        if (st is UpdateState.Ready) {
            AkButton("Install ${st.manifest.versionName}", { if (!ctl.install()) ctx.startActivity(ctl.unknownAppsIntent()) }, Modifier.fillMaxWidth(), enabled = !busy)
            AkButton("Later", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Tonal)
        }
        if (st is UpdateState.Failed) when (kind) {
            UpdateText.Kind.Verification -> {
                if (m != null) AkButton("Try again", { ctl.download(m) }, Modifier.fillMaxWidth(), enabled = !busy) else AkButton("Check again", ctl::checkNow, Modifier.fillMaxWidth())
                ctl.source?.let { src -> AkButton("Report a problem", { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${src.owner}/${src.repo}/issues/new")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, Modifier.fillMaxWidth(), BtnKind.Tonal) }
                AkButton("Dismiss", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Outline)
            }
            UpdateText.Kind.WrongKey -> {
                AkButton("Delete the file", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Danger)
            }
            UpdateText.Kind.Waiting -> {
                if (m != null) AkButton("Try now", { ctl.download(m) }, Modifier.fillMaxWidth(), enabled = !busy)
                AkButton("Cancel", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Tonal)
            }
            else -> {
                if (m != null) AkButton("Download ${UpdateText.size(m.apkSize)}", { ctl.download(m) }, Modifier.fillMaxWidth(), enabled = !busy)
                AkButton("OK", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Tonal)
            }
        }
        if (st is UpdateState.UpToDate) AkButton("OK", ctl::dismiss, Modifier.fillMaxWidth(), BtnKind.Tonal)
        if (st is UpdateState.Idle || st is UpdateState.UpToDate || st is UpdateState.Available || st is UpdateState.Ready || st is UpdateState.Failed)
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
private fun Checking(title: String, sub: String) {
    val c = Ak.colors
    Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    Text(sub, color = c.muted, fontSize = 13.sp)
}

@Composable
private fun Stages(s: UpdateState) {
    UpdateText.stages(s)?.forEach { StageRow(it.title, it.state, it.detail) }
}

/** The release block of the design: name, "You have X . size", what is new, and the reassurance about data. */
@Composable
private fun Release(m: ReleaseManifest, showSize: Boolean = true) {
    val c = Ak.colors
    Text("AndroKern ${m.versionName}", color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    Text("You have ${BuildInfo.versionName}" + if (showSize) " \u00b7 ${UpdateText.size(m.apkSize)}" else "", color = c.muted, fontSize = 13.sp)
    val items = UpdateText.bullets(m.changelog)
    if (items.isNotEmpty()) {
        SectionLabel("What is new")
        items.forEach { Text("\u2022  $it", color = c.text, fontSize = 14.sp, lineHeight = 20.sp) }
    }
    FlowNotice("Updates replace only the app. Your system and files are not changed by the install itself.")
}
