package dev.androkern.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.Startup
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.StateAction
import dev.androkern.app.ui.StateCard

/** What an [Startup.Outcome] says on screen, as plain data so it can be unit tested (design: PhoneStates / TabletStates). */
data class OutcomeCopy(val title: String, val body: String, val detail: String? = null)

fun outcomeCopy(outcome: Startup.Outcome): OutcomeCopy? = when (outcome) {
    is Startup.Outcome.SafeMode -> OutcomeCopy("Started in safe mode",
        "AndroKern did not start ${outcome.bootAttempts} times in a row. Your files and system are untouched.")
    is Startup.Outcome.TooOld -> OutcomeCopy("Your data is from a newer version",
        "This app is older than the data on this device, so it will not touch it. Update AndroKern to continue.",
        "Data schema ${outcome.stored}; this build supports ${outcome.supported}.")
    is Startup.Outcome.Failed -> OutcomeCopy("Startup failed", outcome.message)
    is Startup.Outcome.Ready -> null
}

/** Where "Check for update" goes when the in-app updater is not reachable from the start-up screens. */
const val RELEASES_URL = "https://github.com/PrayasJ/AndroKern/releases"

/**
 * Safe mode, data written by a newer app, or a failed start: a centered state card says what happened and what is safe.
 * [onCheckUpdate] and [onBackup] are the "data too new" actions; a button is left out when its callback is null.
 */
@Composable
fun OutcomeScreen(
    outcome: Startup.Outcome, onLeaveSafeMode: () -> Unit, onShareReport: () -> Unit,
    onCheckUpdate: (() -> Unit)? = null, onBackup: (() -> Unit)? = null,
) {
    val c = Ak.colors
    val copy = outcomeCopy(outcome) ?: return
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val actions = when (outcome) {
                // "Open safe terminal" from the design needs a terminal that starts without the normal start-up: deferred.
                is Startup.Outcome.SafeMode -> listOf(StateAction("Try normal start", onLeaveSafeMode, BtnKind.Primary), StateAction("Share report", onShareReport))
                is Startup.Outcome.TooOld -> listOfNotNull(
                    onCheckUpdate?.let { StateAction("Check for update", it, BtnKind.Primary) },
                    onBackup?.let { StateAction("Back up files first", it) },
                    StateAction("Share report", onShareReport),
                )
                else -> listOf(StateAction("Share report", onShareReport, BtnKind.Primary))
            }
            StateCard(HexState.Failed, copy.title, copy.body, actions, Modifier.padding(top = 24.dp), extra = copy.detail?.let { d ->
                { Text(d, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp) }
            })
            when (outcome) {
                is Startup.Outcome.SafeMode -> ReportView("Diagnostics", outcome.report)
                is Startup.Outcome.Failed -> outcome.report?.let { ReportView("Diagnostics", it) }
                else -> {}
            }
            Text("Nothing is sent automatically.", color = c.muted, fontSize = 13.sp)
        }
    }
}
