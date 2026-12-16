package dev.androkern.app.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind

/** The adb command that lifts Android's limit on background child processes (Android 12+ kills them beyond 32 in total). */
private const val PHANTOM_FIX = "adb shell \"/system/bin/device_config set_sync_disabled_for_tests persistent; " +
    "/system/bin/device_config put activity_manager max_phantom_processes 2147483647; " +
    "settings put global settings_enable_monitor_phantom_procs false\""

/**
 * "Keep Linux running": the three things that decide whether shells and installs survive in the background.
 * Status rows refresh when the app returns from a system settings screen.
 */
@Composable
fun KeepRunningCard() {
    val c = Ak.colors
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    @Suppress("UNUSED_EXPRESSION") tick
    val notifOk = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val battOk = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    val clipboard = LocalClipboardManager.current

    AkCard {
        Text("Keep Linux running", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Android can stop background programs to save power. These settings keep terminals and installs alive.",
            color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Notification", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Shows that sessions are running, which keeps them alive.", color = c.muted, fontSize = 13.sp)
            }
            if (notifOk) Pill("On") else { Pill("Off", PillKind.Warn) }
        }
        if (!notifOk) AkButton("Open notification settings", {
            ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, Modifier.fillMaxWidth(), BtnKind.Tonal)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Battery", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Choose \u201cUnrestricted\u201d for AndroKern.", color = c.muted, fontSize = 13.sp)
            }
            if (battOk) Pill("Unrestricted") else Pill("Optimized", PillKind.Warn)
        }
        if (!battOk) AkButton("Open battery settings", {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, Modifier.fillMaxWidth(), BtnKind.Tonal)
        Text("Background process limit", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
        Text("Android 12 and later stops background child processes once the device has more than 32. The desktop and big builds can hit this " +
            "(it is not needed for a plain terminal). Pick one way to lift the limit:", color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
        WayRow("Shizuku", "One tap, no computer. Needs Shizuku running.", "Easiest")
        WayRow("Developer options", "On Android 14 and later: turn on \u201cDisable child process restrictions\u201d.", null)
        if (Build.VERSION.SDK_INT >= 34) AkButton("Open developer options", {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, Modifier.fillMaxWidth(), BtnKind.Tonal)
        WayRow("adb command", "Run it once from a computer with USB or wireless debugging. Copy it from here.", null)
        dev.androkern.app.keeprunning.ShizukuFixSection()
        Text(PHANTOM_FIX, color = c.text, fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 17.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.deep).padding(14.dp))
        AkButton("Copy the adb command", { clipboard.setText(AnnotatedString(PHANTOM_FIX)) }, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
}

/** One of the "three ways" of the design: a title (with an optional pill) and one line of help. */
@Composable
private fun WayRow(title: String, sub: String, pill: String?) {
    val c = Ak.colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surf2).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(sub, color = c.muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (pill != null) Pill(pill)
    }
}
