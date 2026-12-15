package dev.androkern.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.Startup
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind

/** Safe mode, data written by a newer app, or a failed start: a red-tinted card says what happened and what is safe. */
@Composable
fun OutcomeScreen(outcome: Startup.Outcome, onLeaveSafeMode: () -> Unit, onShareReport: () -> Unit) {
    val c = Ak.colors
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HexMark(36.dp)
                Text("AndroKern", color = c.text, fontWeight = FontWeight.Bold, fontSize = 24.sp, modifier = Modifier.weight(1f))
                Pill(when (outcome) { is Startup.Outcome.SafeMode -> "Safe mode"; is Startup.Outcome.TooOld -> "Update needed"; else -> "Not started" }, PillKind.Bad)
            }
            when (outcome) {
                is Startup.Outcome.SafeMode -> {
                    AkCard(tint = c.redTint) {
                        Text("Safe mode", color = c.red, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("The app failed to start ${outcome.bootAttempts} times in a row, so nothing else was started. Your files were not touched.", color = c.text, fontSize = 15.sp)
                        AkButton("Leave safe mode and retry", onLeaveSafeMode, Modifier.fillMaxWidth(), BtnKind.Danger)
                    }
                    ReportView("Diagnostics", outcome.report)
                }
                is Startup.Outcome.TooOld -> AkCard(tint = c.redTint) {
                    Text("Update the app", color = c.red, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("This data was written by a newer version of AndroKern (schema ${outcome.stored}; this build supports ${outcome.supported}). Your data was not touched.", color = c.text, fontSize = 15.sp)
                }
                is Startup.Outcome.Failed -> {
                    AkCard(tint = c.redTint) {
                        Text("Startup failed", color = c.red, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(outcome.message, color = c.text, fontSize = 15.sp)
                    }
                    outcome.report?.let { ReportView("Diagnostics", it) }
                }
                is Startup.Outcome.Ready -> {}
            }
            AkButton("Share report", onShareReport, Modifier.fillMaxWidth(), BtnKind.Tonal)
            Text("Nothing is sent automatically.", color = c.muted, fontSize = 13.sp)
        }
    }
}
