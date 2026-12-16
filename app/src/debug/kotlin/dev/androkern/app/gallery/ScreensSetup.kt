package dev.androkern.app.gallery

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.home.isRoomy
import dev.androkern.app.setup.AddonCard
import dev.androkern.app.setup.AppChoicePicker
import dev.androkern.app.setup.BackupCard
import dev.androkern.app.setup.BackupSummary
import dev.androkern.app.setup.DesktopOffer
import dev.androkern.app.setup.GpuSection
import dev.androkern.app.setup.InstallFailure
import dev.androkern.app.setup.InstallPhase
import dev.androkern.app.setup.P10kOfferDialog
import dev.androkern.app.setup.SetupScreen
import dev.androkern.app.setup.look.LookStudioEntryCard
import dev.androkern.app.setup.look.LookStudioScreen
import dev.androkern.app.setup.look.LookStudioModel
import dev.androkern.app.setup.look.FakeLookBackend
import dev.androkern.app.setup.look.PreviewState
import dev.androkern.app.setup.look.LocalLookStudioLauncher
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.HexLoader
import dev.androkern.app.ui.HexLoopVariant
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.HexWorking
import dev.androkern.app.ui.StartingScreen
import dev.androkern.installer.AddonStage
import dev.androkern.installer.GpuStage
import dev.androkern.installer.InstallStage
import dev.androkern.installer.guest.LoginShell

/** The scrolling column HomeShell puts every tab in: 900 dp wide at most, 28 dp padding from 600 dp wide, else 16. */
@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    val roomy = isRoomy(LocalConfiguration.current.screenWidthDp)
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(if (roomy) 28.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

private fun main(id: String, group: String, title: String, board: String, source: String, fake: String, content: @Composable GalleryScope.() -> Unit) =
    GalleryScreen(id, group, title, board, source, fake, content = content)

fun baseScreens(): List<GalleryScreen> = loaderScreens() + setupScreens() + addonScreens() + backupScreens() + lookScreens() + homeScreens() + settingsScreens() + flowScreens() + chromeScreens()

// ---------------------------------------------------------------------------------------------------------------- loaders

private fun loaderScreens() = listOf(
    main("splash.starting-checking", "Splash and loaders", "Starting: first line running", "Splash", "ui/StartingScreen.kt", "one line, cursor blinking") { StartingScreen(listOf("checking layout…")) },
    main("splash.starting-three", "Splash and loaders", "Starting: three lines", "Splash", "ui/StartingScreen.kt", "two done, one running") { StartingScreen(listOf("checking layout ✓", "running doctor ✓", "starting Debian")) },
    main("loader.variants", "Splash and loaders", "HexLoader variants", "Loader", "ui/HexLoops.kt", "Draw, Pulse, Fill, Chase") {
        Page {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                for (v in HexLoopVariant.values()) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { HexLoader(72.dp, v); Text(v.name, color = Ak.colors.muted, fontSize = 12.sp) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { for (v in HexLoopVariant.values()) HexLoader(32.dp, v) }
        }
    },
    main("loader.states", "Splash and loaders", "Hex states", "Loader", "ui/HexStates.kt", "Progress 0/42/100, Done, Failed, Paused") {
        Page {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for ((s, f) in listOf(HexState.Progress to 0f, HexState.Progress to 0.42f, HexState.Progress to 1f, HexState.Done to 0f, HexState.Failed to 0f, HexState.Paused to 0f))
                    HexStateMark(s, 64.dp, fraction = f)
            }
            HexWorking(null, 64.dp); HexWorking(0.6f, 64.dp)
        }
    },
)

// ---------------------------------------------------------------------------------------------------------------- setup

private fun setup(id: String, title: String, board: String, fake: String, f: Fakes.() -> Pair<dev.androkern.app.setup.InstallController, dev.androkern.app.setup.WelcomeState?>, offer: ((Fakes) -> DesktopOffer?)? = null, script: (suspend GalleryScript.() -> Unit)? = null) =
    GalleryScreen(id, "Setup", title, board, "setup/SetupScreen.kt", fake, script = script) {
        val (ctl, welcome) = remember { fakes.f() }
        SetupScreen(ctl, onDone = {}, welcome = welcome, desktopOffer = offer?.invoke(fakes), onShareReport = {})
    }

private fun running(f: Fakes, stage: InstallStage, done: Int, bytes: Pair<Long, Long> = 0L to 0L, shell: LoginShell = LoginShell.ZSH, ago: Long = 95_000, line: String = "", elapsed: Boolean = true) =
    f.install {
        poke("phase", InstallPhase.Running); poke("stage", stage); poke("draftShell", shell); poke("draftUser", "prayas")
        finished.addAll(InstallStage.values().take(done)); poke("bytesDone", bytes.first); poke("bytesTotal", bytes.second); poke("lastLine", line)
        log.addAll(listOf("Get:1 http://deb.debian.org/debian trixie/main arm64 git arm64 1:2.47.2-0.2 [8,600 kB]", "Get:2 http://deb.debian.org/debian trixie/main arm64 curl arm64 8.14.1-2 [262 kB]", line).filter { it.isNotEmpty() })
        poke("freeBytesAtStart", 11_200_000_000L); poke("startedAtMs", if (elapsed) SystemClock.elapsedRealtime() - ago else SystemClock.elapsedRealtime())
    }

private fun failed(f: Fakes, failure: InstallFailure, message: String, bytes: Pair<Long, Long> = 0L to 0L) =
    f.install { poke("phase", InstallPhase.Failed(message)); poke("failure", failure); poke("bytesDone", bytes.first); poke("bytesTotal", bytes.second); poke("draftUser", "prayas") }

private fun setupScreens() = listOf(
    setup("setup.welcome-needed", "Welcome: permissions needed", "TabletWelcome", "notifications off, battery optimised, enough space", { install() to welcome(false, false, 11_200) }),
    setup("setup.welcome-allowed", "Welcome: all allowed", "TabletWelcome", "notifications on, battery unrestricted", { install() to welcome(true, true, 11_200) }),
    setup("setup.welcome-lowspace", "Welcome: low storage", "TabletWelcome", "only 210 MB free", { install() to welcome(true, false, 210) }),
    setup("setup.account-empty", "Account form: empty", "TabletSetup", "nothing typed, zsh selected", { install() to null }),
    setup("setup.account-errors", "Account form: errors", "TabletSetup", "Install tapped with nothing typed", { install() to null }, script = { click("Install Debian") }),
    setup("setup.account-mismatch", "Account form: password mismatch", "TabletSetup", "valid user, short password, different repeat", { install() to null },
        script = { type("#0", "prayas"); type("#1", "abc"); type("#2", "abd"); click("Install Debian") }),
    setup("setup.install-preflight", "Install: checking space", "PhoneInstall", "stage 1 running", { running(this, InstallStage.PREFLIGHT, 0, elapsed = false) to null }),
    setup("setup.install-download", "Install: downloading", "PhoneInstall", "stage 2, 18 of 31 MB", { running(this, InstallStage.DOWNLOAD, 1, 18_000_000L to 31_000_000L, ago = 40_000) to null }),
    setup("setup.install-packages", "Install: packages (zsh)", "TabletInstall", "stage 5 running, log lines", { running(this, InstallStage.PACKAGES, 4, line = "Setting up git (1:2.47.2-0.2) ...") to null }),
    setup("setup.install-shell-bash", "Install: shell stage (bash)", "TabletInstall", "stage 7, bash chosen", { running(this, InstallStage.SHELL, 6, shell = LoginShell.BASH) to null }),
    setup("setup.fail-nospace", "Failed: not enough space", "PhoneStates", "NoSpace(need 450, have 210)", { failed(this, InstallFailure.NoSpace(450, 210), "Not enough free space: need about 450 MB, have 210 MB") to null }),
    setup("setup.fail-nospace-unknown", "Failed: disk full mid-download", "PhoneStates", "NoSpace(null, null)", { failed(this, InstallFailure.NoSpace(null, null), "No space left on device", 12_000_000L to 31_000_000L) to null }),
    setup("setup.fail-offline", "Failed: waiting for network", "PhoneStates", "Offline(37 %)", { failed(this, InstallFailure.Offline(37), "Downloading Debian failed: Unable to resolve host", 12_000_000L to 31_000_000L) to null }),
    setup("setup.fail-offline-start", "Failed: offline before start", "PhoneStates", "Offline(null)", { failed(this, InstallFailure.Offline(null), "Downloading Debian failed: Unable to resolve host") to null }),
    setup("setup.fail-cancelled", "Failed: cancelled", "PhoneStates", "Cancelled", { failed(this, InstallFailure.Cancelled, "Downloading Debian failed: cancelled") to null }),
    setup("setup.fail-other", "Failed: other", "PhoneStates", "Other with a long message", { failed(this, InstallFailure.Other("Installing base packages failed: dpkg returned exit code 100: E: Sub-process /usr/bin/dpkg returned an error code (1) while configuring libc6:arm64"), "x") to null }),
    setup("setup.desktop-offer", "Desktop offer", "TabletInstall", "install done, desktop offer without app choice", { install { poke("phase", InstallPhase.Done); poke("draftUser", "prayas") } to null }, offer = { DesktopOffer(1100, 900, {}) }),
    setup("setup.desktop-offer-apps", "Desktop offer with app picker", "TabletInstall", "offer with the (unwired) extra slot filled by AppChoicePicker", { install { poke("phase", InstallPhase.Done); poke("draftUser", "prayas") } to null },
        offer = { f -> DesktopOffer(1100, 900, {}, extra = { AppChoicePicker(f.addon().apps, setOf("firefox"), {}) }) }),
    GalleryScreen("dialog.p10k", "Dialogs", "Set up your prompt? (p10k offer)", "TabletP10k", "setup/P10kOffer.kt", "AlertDialog over an empty screen", capture = Capture.Dialog) { P10kOfferDialog({}, {}) },
)

// ---------------------------------------------------------------------------------------------------------------- add-on, GPU

private fun addonCard(id: String, title: String, fake: String, ready: Boolean = true, script: (suspend GalleryScript.() -> Unit)? = null, capture: Capture = Capture.Layer, setup: dev.androkern.app.setup.AddonController.() -> Unit) =
    GalleryScreen(id, "Desktop add-on", title, "PhoneIntegrations", "setup/AddonCard.kt", fake, script = script, capture = capture) {
        val c = remember { fakes.addon(setup) }
        Page { AddonCard(c, desktopReady = ready) }
    }

private fun addonScreens() = listOf(
    addonCard("addon.not-installed", "Not installed (choose apps)", "default app choice, picker visible") {},
    addonCard("addon.not-installed-nogui", "Not installed, desktop view missing", "desktopReady=false note", ready = false) {},
    addonCard("addon.installing-packages", "Installing: packages", "phase Running, stage PACKAGES") { poke("phase", InstallPhase.Running); poke("stage", AddonStage.PACKAGES); poke("lastLine", "Setting up xfce4-session (4.20.0-1) ...") },
    addonCard("addon.installing-download", "Installing: downloading an app", "stage APPS, 42 %") { poke("phase", InstallPhase.Running); poke("stage", AddonStage.APPS); poke("hasAppDownload", true); poke("progress", 0.42f); poke("lastLine", "zed-linux-aarch64.tar.gz") },
    addonCard("addon.removing", "Removing", "removing=true") { poke("phase", InstallPhase.Running); poke("removing", true) },
    addonCard("addon.changing-apps", "Changing apps", "changingApps=true") { poke("phase", InstallPhase.Running); poke("changingApps", true); poke("stage", AddonStage.PACKAGES) },
    addonCard("addon.error", "Error", "phase Failed with a long apt message") { poke("phase", InstallPhase.Failed("E: Unable to locate package xfce4-whiskermenu-plugin; apt-get returned exit code 100 after 3 retries because the mirror could not be reached")) },
    addonCard("addon.installed", "Installed", "installed, Firefox") { poke("installed", true); poke("selected", setOf("firefox")) },
    addonCard("addon.installed-view-missing", "Installed, desktop view missing", "installed, desktopReady=false", ready = false) { poke("installed", true); poke("selected", setOf("firefox")) },
    addonCard("addon.installed-apps-edit", "Installed: app change pending", "Firefox dropped (browser None), Zed added", script = { click("None"); pause(); click("Zed") }) { poke("installed", true); poke("selected", setOf("firefox")) },
    addonCard("addon.repair", "Update available (repair)", "installed, two missing packages") { poke("installed", true); poke("selected", setOf("firefox", "vscode")); poke("missing", listOf("xfce4-notifyd", "thunar-archive-plugin")) },
    addonCard("addon.repair-unverified", "Update (older install, unverified)", "repairUnverified") { poke("installed", true); poke("missing", listOf("unknown")); poke("repairUnverified", true) },
    addonCard("addon.repairing", "Repairing", "repairing=true") { poke("installed", true); poke("phase", InstallPhase.Running); poke("repairing", true); poke("missing", listOf("xfce4-notifyd")); poke("stage", AddonStage.PACKAGES) },
    addonCard("addon.remove-confirm", "Remove confirmation dialog", "installed, Remove tapped", script = { click("Remove desktop packages") }, capture = Capture.Dialog) { poke("installed", true); poke("selected", setOf("firefox")) },
)

private fun gpu(id: String, title: String, fake: String, installed: String?, setup: dev.androkern.app.setup.GpuController.() -> Unit = {}) =
    GalleryScreen(id, "GPU card", title, "PhoneIntegrations", "setup/GpuCard.kt", fake) {
        val g = remember { fakes.addon().gpu.apply { poke("installedVersion", installed); setup() } }
        Page { dev.androkern.app.ui.AkCard { GpuSection(g) } }
    }

private fun gpuScreens() = listOf(
    gpu("gpu.not-installed", "Not installed", "installedVersion=null", null),
    gpu("gpu.on", "On", "installed, current version", "current") { poke("installedVersion", component.version) },
    gpu("gpu.update", "Update available", "installed an older version", "0.0.1"),
    gpu("gpu.installing-download", "Installing: download", "stage DOWNLOAD 45 %", null) { poke("phase", InstallPhase.Running); poke("stage", GpuStage.DOWNLOAD); poke("bytesDone", 45_000_000L); poke("bytesTotal", 100_000_000L) },
    gpu("gpu.installing-extract", "Installing: unpack", "stage EXTRACT", null) { poke("phase", InstallPhase.Running); poke("stage", GpuStage.EXTRACT) },
    gpu("gpu.removing", "Removing", "removing", "current") { poke("phase", InstallPhase.Running); poke("removing", true) },
    gpu("gpu.error", "Error", "Failed: package not published", null) { poke("phase", InstallPhase.Failed("The GPU package is not published yet.")) },
)

// ---------------------------------------------------------------------------------------------------------------- backup

private fun backup(id: String, title: String, board: String, fake: String, sessions: Boolean = false, setup: dev.androkern.app.setup.BackupController.() -> Unit) =
    GalleryScreen(id, "Backup card", title, board, "setup/BackupCard.kt", fake) {
        val c = remember { fakes.backup(setup) }
        Page { BackupCard(c, sessionsOpen = sessions, onBackup = {}, onRestore = {}) }
    }

private fun backupScreens() = listOf(
    backup("backup.never", "Idle: no backup yet", "TabletBackups", "lastBackupMs=0") { poke("previousHomeMb", -1L) },
    backup("backup.last", "Idle: last backup 3 days ago", "TabletBackups", "lastBackupMs set") { poke("lastBackupMs", System.currentTimeMillis() - 3L * 86_400_000); poke("previousHomeMb", -1L) },
    backup("backup.sessions-open", "Idle: restore disabled (terminals open)", "TabletBackups", "sessionsOpen=true", sessions = true) { poke("previousHomeMb", -1L) },
    backup("backup.previous-home", "Idle: previous files kept", "TabletBackups", "previousHomeMb=812") { poke("previousHomeMb", 812L) },
    backup("backup.running", "Running: backup", "PhoneBackupFlow", "1.2 GB so far, cancellable") { poke("phase", InstallPhase.Running); poke("message", "Backing up…"); poke("doneBytes", 1_200_000_000L); poke("fileName", "androkern-home-20261216-2100.tar.gz") },
    backup("backup.restoring", "Running: restore", "PhoneBackupFlow", "restoring, 62 %") { poke("phase", InstallPhase.Running); poke("restoring", true); poke("doneBytes", 620_000_000L); poke("totalBytes", 1_000_000_000L); poke("fileName", "androkern-home-20261216-2100.tar.gz") },
    backup("backup.done-backup", "Done: backup saved", "PhoneBackupFlow", "summary with sha256") { poke("phase", InstallPhase.Done); poke("summary", BackupSummary("androkern-home-20261216-2100.tar.gz", 1_400_000_000L, "9f2c1a7e5b3d48f0a6c2e1d7b9a4c8f3e0d5b1a2c3e4f5a6b7c8d9e0f1a2b3c4")) },
    backup("backup.done-restore", "Done: restored", "PhoneBackupFlow", "restore summary") { poke("phase", InstallPhase.Done); poke("restoring", true); poke("summary", BackupSummary("androkern-home-20261216-2100.tar.gz", 1_400_000_000L, null)); poke("previousHomeMb", 812L) },
    backup("backup.failed-backup", "Failed: backup", "PhoneBackupFlow", "IOException message") { poke("phase", InstallPhase.Failed("No space left on device")) },
    backup("backup.failed-restore", "Failed: restore", "PhoneBackupFlow", "restoring failed") { poke("phase", InstallPhase.Failed("Not a gzip file")); poke("restoring", true) },
    backup("backup.restore-confirm", "Restore confirmation dialog", "TabletDialogs", "Restore tapped") { poke("previousHomeMb", -1L) }.let {
        GalleryScreen(it.id, it.group, it.title, it.board, it.source, it.fake, capture = Capture.Dialog, script = { click("Restore from a backup") }, content = it.content)
    },
) + gpuScreens()

// ---------------------------------------------------------------------------------------------------------------- look studio

private fun look(id: String, title: String, fake: String, preview: PreviewState, script: (suspend GalleryScript.() -> Unit)? = null) =
    GalleryScreen(id, "Look Studio", title, "-", "setup/look/LookStudioScreen.kt", fake, script = script) {
        val context = androidx.compose.ui.platform.LocalContext.current; val model = remember { LookStudioModel(FakeLookBackend(dev.androkern.app.setup.look.lookCatalogFromAssets(context))) }
        LookStudioScreen(model, preview, onStartPreview = {}, onFinish = {}, stepLabel = "Step 5 of 5")
    }

private fun lookScreens() = listOf(
    look("look.studio-notstarted", "Studio: preview not started", "FakeLookBackend, NotStarted", PreviewState.NotStarted),
    look("look.studio-starting", "Studio: preview starting", "Starting", PreviewState.Starting),
    look("look.studio-unavailable", "Studio: preview unavailable", "Unavailable with message", PreviewState.Unavailable("The desktop could not start: the compositor library is missing from this build.")),
    look("look.studio-area-panel", "Studio: another area", "first non-default chip tapped", PreviewState.NotStarted, script = { click("Panel") }),
    GalleryScreen("look.entry-card", "Look Studio", "Settings entry card", "-", "setup/look/LookStudioEntryUi.kt", "launcher provided") {
        androidx.compose.runtime.CompositionLocalProvider(LocalLookStudioLauncher provides {}) { Page { LookStudioEntryCard() } }
    },
)
