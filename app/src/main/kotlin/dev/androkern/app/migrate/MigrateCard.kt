package dev.androkern.app.migrate

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.installer.Layout

/** The card in Settings and Backups; opens the transfer flow as a full-screen sheet over the app. */
@Composable
fun MigrateCard(layout: Layout, sessionsOpen: Boolean = false, hooks: MigrateHooks = MigrateHooks()) {
    val c = Ak.colors
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val controller = remember { MigrateController(ctx, layout) }
    AkCard {
        Text("Move to another device", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Bring your files, settings and (optionally) the whole system to a new phone or tablet over Wi-Fi. No cloud, no account.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        AkButton("Send or receive a setup", { open = true }, Modifier.fillMaxWidth(), BtnKind.Tonal)
    }
    if (open) {
        DisposableEffect(Unit) { onDispose { if (controller.ui.step != Step.Progress) controller.back() } }
        Dialog({ if (controller.ui.step == Step.ChooseRole || controller.ui.step == Step.Done || controller.ui.step == Step.Error) { controller.back(); open = false } }, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
            Box(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                    MigrateFlow(controller, onClose = { open = false }, hooks = hooks)
                }
            }
        }
    }
}
