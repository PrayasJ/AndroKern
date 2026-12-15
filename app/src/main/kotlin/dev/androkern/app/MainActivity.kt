package dev.androkern.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.androkern.installer.Report
import dev.androkern.installer.Status

class MainActivity : ComponentActivity() {
    private lateinit var startup: Startup

    private fun shareReport(outcome: Startup.Outcome) {
        val report = when (outcome) { is Startup.Outcome.Ready -> outcome.report; is Startup.Outcome.SafeMode -> outcome.report; else -> null }
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, startup.bugReport(report))
        startActivity(android.content.Intent.createChooser(send, "Share AndroKern report"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startup = Startup(this)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var outcome by remember { mutableStateOf(startup.run()) }
                    Screen(outcome, onShareReport = { shareReport(outcome) }) {
                        startup.leaveSafeMode()
                        outcome = startup.run()
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun Screen(outcome: Startup.Outcome, onShareReport: () -> Unit, onLeaveSafeMode: () -> Unit) {
    Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState())) {
        Text("AndroKern", style = MaterialTheme.typography.headlineMedium)
        Text("Phase 1 skeleton: storage layers, migrations, doctor", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        when (outcome) {
            is Startup.Outcome.Ready -> ReportView("Healthy start", outcome.report)
            is Startup.Outcome.SafeMode -> {
                Text("Safe mode: the app failed to start ${outcome.bootAttempts} times in a row, so nothing else was started.",
                    color = MaterialTheme.colorScheme.error)
                Button(onClick = onLeaveSafeMode) { Text("Leave safe mode and retry") }
                ReportView("Diagnostics", outcome.report)
            }
            is Startup.Outcome.TooOld -> Text(
                "This data was written by a newer version of AndroKern (schema ${outcome.stored}; this build supports ${outcome.supported}). " +
                    "Update the app. Your data was not touched.", color = MaterialTheme.colorScheme.error)
            is Startup.Outcome.Failed -> Text("Startup failed: ${outcome.message}", color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onShareReport) { Text("Share report (nothing is sent automatically)") }
    }
}

@androidx.compose.runtime.Composable
private fun ReportView(title: String, report: Report) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    for (r in report.results) {
        val tag = when (r.status) { Status.OK -> "OK  "; Status.WARN -> "WARN"; Status.FAIL -> "FAIL" }
        Text("$tag  ${r.name}: ${r.detail}", style = MaterialTheme.typography.bodySmall)
    }
}
