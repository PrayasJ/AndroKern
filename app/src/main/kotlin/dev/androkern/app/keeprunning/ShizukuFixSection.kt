package dev.androkern.app.keeprunning

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind

const val SHIZUKU_START_ADB = "adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh"
private const val SHIZUKU_SITE = "https://shizuku.rikka.app/"
private const val SHIZUKU_DOWNLOAD = "https://shizuku.rikka.app/download/"

/** The "Fix it for me" part of the Keep Linux running card. Works the same, minus the one-tap path, when Shizuku is absent. */
@Composable
fun ShizukuFixSection() {
    val c = Ak.colors
    val ctx = LocalContext.current
    val ctl = remember { ShizukuFixController(ctx) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        ctl.start()
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) ctl.refresh() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); ctl.stop() }
    }
    fun link(u: String) = ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    val s = ctl.state

    @Composable fun body(t: String) = Text(t, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
    @Composable fun code(vararg lines: String) = Text(lines.joinToString("\n"), color = c.text, fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 17.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.deep).padding(14.dp))
    @Composable fun head(title: String, pill: String, kind: PillKind) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) { Text("Shizuku", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); Text(title, color = c.muted, fontSize = 13.sp) }
        Pill(pill, kind)
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (s) {
            is FixState.Unavailable -> when (s.avail) {
                ShizukuAvail.NotInstalled -> {
                    head("Not installed", "Missing", PillKind.Warn)
                    body("Shizuku is a free app that lets other apps run a few system commands, with your permission and without root. AndroKern would use it once, to lift the background process limit. " +
                        "After installing, start it either way:")
                    body("On this device: Developer options > Wireless debugging, pair, then tap \"Start\" in Shizuku. Needs Android 11 or later.")
                    body("From a computer: run this once, with USB or wireless debugging on:")
                    code(SHIZUKU_START_ADB)
                    AkButton("Get Shizuku", { link(SHIZUKU_DOWNLOAD) }, Modifier.fillMaxWidth(), BtnKind.Tonal)
                    AkButton("How to start Shizuku", { link(SHIZUKU_SITE + "guide/setup/") }, Modifier.fillMaxWidth(), BtnKind.Outline)
                    body("Or use the Developer options toggle or the adb command below.")
                }
                ShizukuAvail.Stopped -> {
                    head("Installed", "Stopped", PillKind.Warn)
                    body("Shizuku has to be started before apps can use it. Open Shizuku, tap \"Start via wireless debugging\", then come back and check again. " +
                        "After a restart Shizuku stops, so this step may need repeating.")
                    AkButton("Open Shizuku", { ShizukuFixBridge.openShizuku(ctx) }, Modifier.fillMaxWidth())
                    AkButton("Check again", { ctl.refresh() }, Modifier.fillMaxWidth(), BtnKind.Tonal)
                }
                ShizukuAvail.TooOld -> {
                    head("Version too old", "Update", PillKind.Warn)
                    body("This version of Shizuku is too old for AndroKern. Update Shizuku, then check again.")
                    AkButton("Get Shizuku", { link(SHIZUKU_DOWNLOAD) }, Modifier.fillMaxWidth(), BtnKind.Tonal)
                    AkButton("Check again", { ctl.refresh() }, Modifier.fillMaxWidth(), BtnKind.Outline)
                }
                else -> {
                    head("Running", "Ready", PillKind.Good)
                    body("Shizuku is running. AndroKern needs your permission to use it. It will run only these two commands, and only after you tap:")
                    code(PhantomFix.CMD_MAX, PhantomFix.CMD_MONITOR)
                    if (s.denied) body("You chose not to be asked again. Open Shizuku and allow AndroKern there.")
                    AkButton(if (s.denied) "Open Shizuku" else "Allow AndroKern", { if (s.denied) ShizukuFixBridge.openShizuku(ctx) else ctl.requestPermission() }, Modifier.fillMaxWidth())
                }
            }
            is FixState.Ready -> {
                head("Allowed", "Ready", PillKind.Good)
                if (s.wasReset) body("Android has reset the limit since it was lifted (this can happen after a restart). You can lift it again.")
                body("This runs two commands through Shizuku, then reads the values back to confirm:")
                code(PhantomFix.CMD_MAX, PhantomFix.CMD_MONITOR)
                AkButton("Fix it for me", { ctl.apply() }, Modifier.fillMaxWidth())
            }
            is FixState.Working -> {
                head(if (s.undoing) "Putting the earlier values back" else "Applying", "Working", PillKind.Info)
                body("Running through Shizuku, then reading the values back. This takes a few seconds.")
            }
            is FixState.Applied -> {
                head("Limit lifted", "Applied", PillKind.Good)
                body("Read back from Android:")
                code("max_phantom_processes = ${s.max.shown()}", "settings_enable_monitor_phantom_procs = ${s.monitor.shown()}")
                body("May need repeating after a restart. This is a one-time change, but Android can reset it when the device reboots; use Check again to see.")
                AkButton("Check again", { ctl.recheck() }, Modifier.fillMaxWidth(), BtnKind.Tonal)
                if (s.snapshot.undoable) AkButton("Undo this change", { ctl.undo() }, Modifier.fillMaxWidth(), BtnKind.Outline)
                else body("These values were already set before AndroKern, so there is nothing to undo.")
            }
            is FixState.Failed -> {
                head("That did not work", "Failed", PillKind.Bad)
                body(s.message)
                body("You can try again, or run it yourself with the options below.")
                AkButton("Try again", { ctl.apply() }, Modifier.fillMaxWidth())
            }
        }
    }
}

private fun Reading.shown() = when (this) { Reading.Unset -> "not set"; is Reading.Set -> value; Reading.Unreadable -> "unreadable" }
