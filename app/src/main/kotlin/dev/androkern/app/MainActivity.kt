package dev.androkern.app

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import dev.androkern.app.terminal.SessionRegistry
import dev.androkern.app.terminal.TabBar
import dev.androkern.app.terminal.TerminalScreen
import dev.androkern.app.terminal.TerminalSessions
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.layout.safeDrawingPadding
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

    private var backupController: dev.androkern.app.setup.BackupController? = null
    private val pickBackupTarget = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/gzip")) { uri -> uri?.let { backupController?.backupTo(it) } }
    private val pickBackupSource = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> uri?.let { backupController?.restoreFrom(it) } }
    private val notificationPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Debug builds only: use another data root under files/ (the device tests install into e2e-bash and keep it).
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        val sub = if (debuggable) intent.getStringExtra("root")?.takeIf { Regex("[A-Za-z0-9_-]+").matches(it) } else null
        startup = if (sub != null) Startup(this, java.io.File(filesDir, sub)) else Startup(this)
        setContent {
            dev.androkern.app.ui.AndroKernTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var outcomeOrNull by remember { mutableStateOf<Startup.Outcome?>(null) }
                    var startLines by remember { mutableStateOf(listOf("checking layout…")) }
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        // Startup does file and process work (layout, doctor, proot probe): keep it off the UI thread, and
                        // show the "starting" screen at least briefly so it never just flashes.
                        val t0 = System.currentTimeMillis()
                        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { startup.run() }
                        startLines = listOf("checking layout ✓", "running doctor ✓")
                        kotlinx.coroutines.delay((650 - (System.currentTimeMillis() - t0)).coerceAtLeast(0))
                        outcomeOrNull = result
                    }
                    val outcome = outcomeOrNull
                    if (outcome == null) { dev.androkern.app.ui.StartingScreen(startLines); return@Surface }

                    var showTerminal by remember { mutableStateOf(false) }
                    var selectedId by remember { mutableStateOf(-1) }
                    val tabs = SessionRegistry.tabs
                    var setupVersion by remember { mutableStateOf(0) }
                    val account = remember(outcome, setupVersion) { TerminalSessions.account(startup.layout) }
                    val addonController = remember { dev.androkern.app.setup.AddonController(this@MainActivity, startup.layout) }
                    val backup = remember { dev.androkern.app.setup.BackupController(this@MainActivity, startup.layout).also { backupController = it } }
                    val installer = remember { dev.androkern.app.setup.InstallController(this@MainActivity, startup.layout) }
                    val current = tabs.firstOrNull { it.id == selectedId } ?: tabs.lastOrNull()
                    fun newTab() { account?.let { selectedId = SessionRegistry.open(this@MainActivity, startup.layout, it).id } }
                    if (showTerminal && current != null) {
                        BackHandler { showTerminal = false } // the sessions keep running
                        androidx.compose.runtime.key(current.id) {
                            TerminalScreen(current.session, current.client, TerminalSessions.typeface(startup.layout),
                                header = { TabBar(tabs, current.id, { selectedId = it.id }, { SessionRegistry.close(it) }, ::newTab) })
                        }
                    } else {
                        showTerminal = false
                        if (account == null && outcome is Startup.Outcome.Ready) {
                            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                dev.androkern.app.setup.SetupScreen(installer, onDone = { setupVersion++ })
                            }
                            return@Surface
                        }
                        Screen(
                            outcome,
                            account = account,
                            onOpenTerminal = { _ ->
                                if (android.os.Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                if (tabs.isEmpty()) newTab()
                                showTerminal = true
                            },
                            onShareReport = { shareReport(outcome) },
                            addon = {
                                dev.androkern.app.setup.AddonCard(addonController)
                                Spacer(Modifier.height(24.dp))
                                dev.androkern.app.setup.BackupCard(backup, sessionsOpen = tabs.isNotEmpty(),
                                    onBackup = { pickBackupTarget.launch("androkern-home-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}.tar.gz") },
                                    onRestore = { pickBackupSource.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream")) })
                            },
                        ) {
                            startup.leaveSafeMode()
                            outcomeOrNull = startup.run()
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun Screen(outcome: Startup.Outcome, account: dev.androkern.app.terminal.GuestAccount?, onOpenTerminal: (String) -> Unit, onShareReport: () -> Unit, addon: @androidx.compose.runtime.Composable () -> Unit, onLeaveSafeMode: () -> Unit) {
    Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState())) {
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
        if (account != null && outcome is Startup.Outcome.Ready) {
            Button(onClick = { onOpenTerminal(account.user) }) { Text("Open terminal (${account.user}, ${account.shell})") }
            Spacer(Modifier.height(24.dp))
            addon()
            Spacer(Modifier.height(24.dp))
        }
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
