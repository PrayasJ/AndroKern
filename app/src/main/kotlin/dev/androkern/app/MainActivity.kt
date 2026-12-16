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
import androidx.compose.runtime.collectAsState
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

    /** The user left the app by themselves: the start was healthy (a crash never reaches onStop). */
    override fun onStop() { super.onStop(); if (::startup.isInitialized) startup.markHealthy() }

    private var backupController: dev.androkern.app.setup.BackupController? = null
    private val pickBackupTarget = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/gzip")) { uri -> uri?.let { backupController?.backupTo(it) } }
    private val pickBackupSource = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> uri?.let { backupController?.restoreFrom(it) } }
    private val notificationPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { welcomeState?.refresh() }
    private var welcomeState: dev.androkern.app.setup.WelcomeState? = null

    /** Back from Android's permission or battery screens: the welcome rows show the new state. */
    override fun onResume() { super.onResume(); welcomeState?.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark by default: light system-bar icons on the dark background even when the system theme is light.
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // Debug builds only: use another data root under files/ (the device tests install into e2e-bash and keep it).
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        val sub = dev.androkern.installer.DebugRoot.resolve(debuggable, intent.getStringExtra("root"))
        startup = if (sub != null) Startup(this, java.io.File(filesDir, sub)) else Startup(this)
        // Existing Debian installs get ssh and a working sudo account. Home files are not touched.
        Thread({
            runCatching {
                val catalog = dev.androkern.installer.catalog.Catalog { assets.open("catalog/$it").bufferedReader().readText() }
                dev.androkern.installer.InstallRunner(
                    startup.layout, dev.androkern.installer.StateStore(startup.layout),
                    dev.androkern.installer.Journal(java.io.File(startup.layout.state, "journal.log")),
                    dev.androkern.installer.InstallPlan(catalog.debian, catalog.zsh, catalog.bash, catalog.fonts),
                    java.io.File(applicationInfo.nativeLibraryDir), dev.androkern.installer.exec.ProcessRunner(),
                    dev.androkern.installer.net.Downloader(),
                ).repairBase { android.util.Log.i("AndroKern", it.take(200)) }
            }.onFailure { startup.log.w("repair", it.message ?: it.javaClass.simpleName) }
        }, "base-repair").start()
        val themeCtl = dev.androkern.app.ui.ThemeController(startup.layout)
        dev.androkern.app.setup.look.LookAdapter.register()
        // Apply the (off by default) link hand-off setting to the guest and start/stop its listener.
        Thread({ runCatching { dev.androkern.app.files.FilesAccess.syncUrlHandoff(this, startup.layout) } }, "files-sync").start()
        setContent {
            val systemDark = (androidx.compose.ui.platform.LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val dark = themeCtl.setting.isDark(systemDark)
            androidx.compose.runtime.LaunchedEffect(dark) {
                // System-bar icons follow the chosen theme (not Android's): light icons on dark, dark icons on light.
                val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            dev.androkern.app.ui.AndroKernTheme(dark = dark, controller = themeCtl) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var outcomeOrNull by remember { mutableStateOf<Startup.Outcome?>(null) }
                    var startLines by remember { mutableStateOf(listOf("checking layout…")) }
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        // Startup does file and process work (layout, doctor, proot probe): keep it off the UI thread, and
                        // show the "starting" screen at least briefly so it never just flashes.
                        val t0 = System.currentTimeMillis()
                        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { startup.run() }
                        startLines = listOf("checking layout ✓", "running doctor ✓", "starting Debian")
                        kotlinx.coroutines.delay((650 - (System.currentTimeMillis() - t0)).coerceAtLeast(0))
                        outcomeOrNull = result
                    }
                    val outcome = outcomeOrNull
                    if (outcome == null) { dev.androkern.app.ui.StartingScreen(startLines); return@Surface }

                    var showTerminal by remember { mutableStateOf(false) }
                    var showDesktop by remember { mutableStateOf(intent?.getBooleanExtra(dev.androkern.app.desktop.DesktopService.EXTRA_OPEN_DESKTOP, false) == true && dev.androkern.app.desktop.Desktop.runner.state.value !is dev.androkern.app.desktop.DesktopState.Stopped) }
                    val desktopState by dev.androkern.app.desktop.Desktop.state.collectAsState()
                    var selectedId by remember { mutableStateOf(-1) }
                    val tabs = SessionRegistry.tabs
                    var setupVersion by remember { mutableStateOf(0) }
                    val account = remember(outcome, setupVersion) { TerminalSessions.account(startup.layout) }
                    val addonController = remember { dev.androkern.app.setup.AddonController(this@MainActivity, startup.layout).also { it.syncScripts() } }
                    val backup = remember { dev.androkern.app.setup.BackupController(this@MainActivity, startup.layout).also { backupController = it } }
                    val installer = remember { dev.androkern.app.setup.InstallController(this@MainActivity, startup.layout) }
                    val welcome = remember { dev.androkern.app.setup.WelcomeState(this@MainActivity, startup.layout, installer.needMb).also { w ->
                        w.requestNotifications = { if (android.os.Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
                        welcomeState = w
                    } }
                    var p10kOffer by remember { mutableStateOf(false) }
                    // Look Studio ("Make it yours"): offered once when the desktop add-on finished installing in this run, and reachable
                    // from Settings. Needs a backend (LookBackends.factory); without one nothing here shows.
                    var lookOpen by remember { mutableStateOf(false) }
                    var lookOffered by remember { mutableStateOf(false) }
                    val addonWasInstalled = remember { addonController.installed }
                    androidx.compose.runtime.LaunchedEffect(addonController.installed) {
                        if (!addonWasInstalled && addonController.installed && !lookOffered && dev.androkern.app.setup.look.LookBackends.offerDue(startup.layout)) { lookOffered = true; lookOpen = true }
                    }
                    val current = tabs.firstOrNull { it.id == selectedId } ?: tabs.lastOrNull()
                    fun newTab() { account?.let { selectedId = SessionRegistry.open(this@MainActivity, startup.layout, it).id } }
                    if (showDesktop) {
                        // Back leaves the desktop running; the menu and the notification stop it.
                        dev.androkern.app.desktop.DesktopScreen(
                            onBack = { showDesktop = false },
                            onStop = { dev.androkern.app.desktop.DesktopService.stop(this@MainActivity) },
                            onRetry = { dev.androkern.app.desktop.DesktopService.start(this@MainActivity, startup.layout) },
                        )
                        return@Surface
                    }
                    if (showTerminal && current != null) {
                        BackHandler { showTerminal = false } // the sessions keep running
                        if (p10kOffer) dev.androkern.app.setup.P10kOfferDialog(
                            onRun = { p10kOffer = false; dev.androkern.app.setup.markP10kOffered(startup.layout); current.session.write(dev.androkern.app.setup.SetupModel.p10kCommand(dev.androkern.installer.guest.GuestScripts.P10K_WIZARD)) },
                            onSkip = { p10kOffer = false; dev.androkern.app.setup.markP10kOffered(startup.layout) },
                        )
                        androidx.compose.runtime.key(current.id) {
                            TerminalScreen(current.session, current.client, TerminalSessions.typeface(startup.layout),
                                header = { TabBar(tabs, current.id, { selectedId = it.id }, { SessionRegistry.close(it) }, ::newTab) })
                        }
                    } else {
                        showTerminal = false
                        if (account == null && outcome is Startup.Outcome.Ready) {
                            dev.androkern.app.setup.SetupScreen(
                                installer, onDone = { setupVersion++ }, welcome = welcome,
                                desktopOffer = dev.androkern.app.setup.DesktopOffer(addonController.addon.diskMb, addonController.addon.ramMb, onSetUp = { addonController.install() }),
                                onShareReport = { shareReport(outcome) },
                            )
                            return@Surface
                        }
                        if (outcome !is Startup.Outcome.Ready || account == null) {
                            dev.androkern.app.home.OutcomeScreen(outcome, onLeaveSafeMode = { startup.leaveSafeMode(); outcomeOrNull = startup.run() }, onShareReport = { shareReport(outcome) },
                                onCheckUpdate = { runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(dev.androkern.app.home.RELEASES_URL))) } },
                                onBackup = { pickBackupTarget.launch("androkern-home-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}.tar.gz") })
                            return@Surface
                        }
                        if (lookOpen) {
                            dev.androkern.app.setup.look.LookStudioHost(startup.layout, addonController, onClose = { lookOpen = false })
                            return@Surface
                        }
                        val openTerminal = {
                            if (android.os.Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            if (tabs.isEmpty()) account.let { selectedId = SessionRegistry.restoreOrOpen(this@MainActivity, startup.layout, it).id }
                            showTerminal = true
                            if (dev.androkern.app.setup.shouldOfferP10k(startup.layout, account.user, account.shell)) p10kOffer = true
                        }
                        androidx.compose.runtime.CompositionLocalProvider(
                            dev.androkern.app.setup.look.LocalLookStudioLauncher provides (if (addonController.installed && dev.androkern.app.setup.look.LookBackends.available) ({ lookOpen = true }) else null),
                        ) {
                        dev.androkern.app.home.HomeShell(
                            account = account,
                            debianVersion = remember(outcome, setupVersion) { runCatching { dev.androkern.installer.StateStore(startup.layout).load().get("component.debian") }.getOrNull()?.substringBefore('.') ?: "13" },
                            report = outcome.report, tabs = tabs, layout = startup.layout, addon = addonController, backup = backup,
                            onOpenTerminal = openTerminal,
                            onOpenTab = { t -> selectedId = t.id; showTerminal = true },
                            onCloseTab = { SessionRegistry.close(it) },
                            onNewSession = { newTab(); showTerminal = true },
                            onBackup = { pickBackupTarget.launch("androkern-home-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}.tar.gz") },
                            onRestore = { pickBackupSource.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream")) },
                            onShareReport = { shareReport(outcome) },
                            desktop = dev.androkern.app.desktop.DesktopControls(
                                state = desktopState, available = dev.androkern.app.desktop.Desktop.available,
                                onOpen = {
                                    if (android.os.Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    if (!desktopState.let { it is dev.androkern.app.desktop.DesktopState.Starting || it is dev.androkern.app.desktop.DesktopState.Running }) {
                                        dev.androkern.app.desktop.DesktopService.start(this@MainActivity, startup.layout)
                                    }
                                    showDesktop = true
                                },
                                onStop = { dev.androkern.app.desktop.DesktopService.stop(this@MainActivity) },
                            ),
                        )
                        }
                    }
                }
            }
        }
    }
}
