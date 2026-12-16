package dev.androkern.app.gallery

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.androkern.app.Startup
import dev.androkern.app.desktop.DesktopControls
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.desktop.DesktopMenu
import dev.androkern.app.home.HomeShell
import dev.androkern.app.home.OutcomeScreen
import dev.androkern.app.home.SettingsTab
import dev.androkern.app.home.isRoomy
import dev.androkern.app.keeprunning.FixState
import dev.androkern.app.keeprunning.LocalShizukuFixOverride
import dev.androkern.app.keeprunning.Reading
import dev.androkern.app.keeprunning.ShizukuAvail
import dev.androkern.app.keeprunning.ShizukuFixController
import dev.androkern.app.keeprunning.Snapshot
import dev.androkern.app.home.KeepRunningCard
import dev.androkern.app.migrate.ErrorInfo
import dev.androkern.app.migrate.ErrorKind
import dev.androkern.app.migrate.Found
import dev.androkern.app.migrate.MigrateFlow
import dev.androkern.app.migrate.MigrateHooks
import dev.androkern.app.migrate.MigrateUi
import dev.androkern.app.migrate.Role
import dev.androkern.app.migrate.Step
import dev.androkern.app.setup.InstallPhase
import dev.androkern.app.terminal.ExtraKey
import dev.androkern.app.terminal.ExtraKeys
import dev.androkern.app.terminal.ExtraKeysRow
import dev.androkern.app.terminal.Modifiers
import dev.androkern.app.terminal.TabBar
import dev.androkern.app.ui.Ak
import dev.androkern.installer.migrate.DeviceInfo
import dev.androkern.installer.migrate.Estimate
import dev.androkern.installer.migrate.Inventory
import dev.androkern.installer.migrate.Item
import dev.androkern.installer.migrate.PlanSummary
import dev.androkern.installer.migrate.Selection
import dev.androkern.installer.migrate.Sensitive

// ---------------------------------------------------------------------------------------------------------------- home

private fun shell(
    id: String, title: String, board: String, fake: String, tabs: Int = 0, report: (Fakes) -> dev.androkern.installer.Report = { it.reportOk },
    desktop: DesktopControls = DesktopControls(), script: (suspend GalleryScript.() -> Unit)? = null, addon: dev.androkern.app.setup.AddonController.() -> Unit = {},
) = GalleryScreen(id, "Home", title, board, "home/HomeShell.kt", fake, script = script) {
    val tabList = remember { fakes.tabs(tabs) }
    val a = remember { fakes.addon(addon) }
    val b = remember { fakes.backup { poke("previousHomeMb", -1L) } }
    HomeShell(
        account = fakes.account, debianVersion = fakes.debianVersion, report = report(fakes), tabs = tabList, layout = fakes.layout, addon = a, backup = b,
        onOpenTerminal = {}, onOpenTab = {}, onCloseTab = {}, onNewSession = {}, onBackup = {}, onRestore = {}, onShareReport = {}, desktop = desktop,
    )
}

private val installedAddon: dev.androkern.app.setup.AddonController.() -> Unit = { poke("installed", true); poke("selected", setOf("firefox")) }

fun homeScreens() = listOf(
    shell("home.fresh", "Home: nothing installed yet beyond Debian", "PhoneHome", "no tabs, desktop add-on dashed (not installed)"),
    shell("home.desktop-ready", "Home: desktop installed, stopped", "TabletHome", "add-on installed, compositor available", desktop = DesktopControls(DesktopState.Stopped, available = true), addon = installedAddon),
    shell("home.running", "Home: two sessions and desktop running", "TabletHome", "2 tabs, DesktopState.Running", tabs = 2, desktop = DesktopControls(DesktopState.Running, available = true), addon = installedAddon),
    shell("home.warn", "Home: doctor warning, desktop starting", "PhoneHome", "1 tab, Starting, report with WARN", tabs = 1, report = { it.reportWarn }, desktop = DesktopControls(DesktopState.Starting, available = true), addon = installedAddon),
    shell("home.problem", "Home: doctor problem, desktop failed", "PhoneHome", "report with FAIL, DesktopState.Failed", report = { it.reportFail }, desktop = DesktopControls(DesktopState.Failed("The compositor exited with code 11 (SIGSEGV) right after start"), available = true), addon = installedAddon),
    shell("home.many-sessions", "Home: nine sessions", "PhoneHome", "9 tabs", tabs = 9, addon = installedAddon),
    shell("home.sessions-empty", "Sessions: empty", "PhoneSessions", "no tabs, desktop off", script = { click("Sessions") }),
    shell("home.sessions-one", "Sessions: one", "TabletSessions", "one tab", tabs = 1, script = { click("Sessions") }),
    shell("home.sessions-many", "Sessions: five and the desktop", "TabletSessionStates", "5 tabs + running desktop", tabs = 5, desktop = DesktopControls(DesktopState.Running, available = true), addon = installedAddon, script = { click("Sessions") }),
    shell("home.sessions-starting", "Sessions: desktop starting", "TabletSessionStates", "Starting", desktop = DesktopControls(DesktopState.Starting, available = true), addon = installedAddon, script = { click("Sessions") }),
    shell("home.backups", "Backups tab", "TabletBackups", "BackupCard + MigrateCard", tabs = 1, script = { click("Backups") }),
    shell("home.settings", "Settings tab", "TabletSettings", "list (phone) or list + Appearance (tablet)", script = { click("Settings") }),
)

// ---------------------------------------------------------------------------------------------------------------- settings

private fun settings(id: String, title: String, board: String, source: String, fake: String, row: String?, report: (Fakes) -> dev.androkern.installer.Report = { it.reportOk },
                     extra: (suspend GalleryScript.() -> Unit)? = null, capture: Capture = Capture.Layer, wrap: @Composable (@Composable () -> Unit) -> Unit = { it() }) =
    GalleryScreen(id, "Settings", title, board, source, fake, capture = capture, script = if (row == null && extra == null) null else ({ row?.let { click(it); pause() }; extra?.invoke(this) })) {
        val roomy = isRoomy(LocalConfiguration.current.screenWidthDp)
        wrap { Page { SettingsTab(report(fakes), {}, fakes.layout, fakes.debianVersion, roomy) } }
    }

private val ABOUT = "home/SettingsTab.kt"

fun settingsScreens() = listOf(
    settings("settings.root", "Settings: list", "PhoneSettings", "home/SettingsTab.kt", "phone: rows; tablet: rows + Appearance", null),
    settings("settings.root-warn", "Settings: list with doctor warning", "PhoneSettings", "home/SettingsTab.kt", "report WARN adds a Check pill", null, { it.reportWarn }),
    settings("settings.appearance", "Appearance", "PhoneSettingsTheme", "home/AppearanceCard.kt", "theme follows the matrix", "Appearance"),
    settings("settings.appearance-with-look", "Appearance with Look Studio entry", "PhoneSettingsTheme", "home/AppearanceCard.kt", "launcher provided", "Appearance",
        wrap = { c -> CompositionLocalProvider(dev.androkern.app.setup.look.LocalLookStudioLauncher provides {}) { c() } }),
    settings("settings.desktop", "Desktop (scale)", "TabletSettings", "home/DesktopSettingsCard.kt", "sandbox DesktopSettings", "Desktop"),
    settings("settings.files", "Files and sharing", "PhoneIntegrations", "home/FilesCard.kt", "sandbox layout (no home folder)", "Files and sharing"),
    settings("settings.updates", "Updates card (flavor default)", "PhoneUpdate", "home/UpdatesCard.kt", "fdroid: store note; github: controller on sandbox", "Updates"),
    settings("settings.transfer", "Move to another device (card)", "PhoneMigrateStates", "migrate/MigrateCard.kt", "card only", "Move to another device"),
    settings("settings.keeprunning", "Keep Linux running (real device state)", "PhoneKeepRunning", "home/KeepRunningCard.kt", "notification/battery rows reflect this device", "Keep Linux running"),
    settings("settings.report", "Report a problem", "PhoneHelp", ABOUT, "static", "Report"),
    settings("settings.doctor-ok", "Doctor: all passed", "PhoneSettings", ABOUT, "report OK", "Doctor"),
    settings("settings.doctor-warn", "Doctor: warning", "PhoneSettings", ABOUT, "report WARN", "Doctor", { it.reportWarn }),
    settings("settings.doctor-fail", "Doctor: problem with long detail", "PhoneSettings", ABOUT, "report FAIL", "Doctor", { it.reportFail }),
    settings("settings.about", "About", "PhoneAbout", ABOUT, "static + systems list", "About"),
    settings("settings.licences", "Open-source licences (dialog)", "PhoneAbout", "home/OpenSourceLicenses.kt", "About, licences tapped", "About", capture = Capture.Dialog, extra = { click("Open-source") }),
)

// ---------------------------------------------------------------------------------------------------------------- flows

private fun shizuku(id: String, title: String, fake: String, state: FixState, step: Int = 0) =
    GalleryScreen(id, "Keep running", title, "PhoneKeepRunning", "keeprunning/ShizukuFixSection.kt", fake) {
        val ctl = remember { ShizukuFixController(fakes.ctx).also { it.poke("state", state); it.poke("progressStep", step) } }
        CompositionLocalProvider(LocalShizukuFixOverride provides ctl) { Page { KeepRunningCard() } }
    }

private fun shizukuScreens() = listOf(
    shizuku("keeprunning.shizuku-missing", "Shizuku not installed", "Unavailable(NotInstalled)", FixState.Unavailable(ShizukuAvail.NotInstalled)),
    shizuku("keeprunning.shizuku-stopped", "Shizuku stopped", "Unavailable(Stopped)", FixState.Unavailable(ShizukuAvail.Stopped)),
    shizuku("keeprunning.shizuku-old", "Shizuku too old", "Unavailable(TooOld)", FixState.Unavailable(ShizukuAvail.TooOld)),
    shizuku("keeprunning.shizuku-permission", "Shizuku needs permission", "Unavailable(NeedsPermission)", FixState.Unavailable(ShizukuAvail.NeedsPermission)),
    shizuku("keeprunning.shizuku-denied", "Shizuku permission denied", "NeedsPermission, denied", FixState.Unavailable(ShizukuAvail.NeedsPermission, denied = true)),
    shizuku("keeprunning.shizuku-ready", "Shizuku ready", "Ready", FixState.Ready()),
    shizuku("keeprunning.shizuku-reset", "Shizuku ready after reset", "Ready(wasReset)", FixState.Ready(wasReset = true)),
    shizuku("keeprunning.shizuku-working", "Shizuku applying", "Working, step 1", FixState.Working(false), 1),
    shizuku("keeprunning.shizuku-undoing", "Shizuku undoing", "Working(undoing), step 2", FixState.Working(true), 2),
    shizuku("keeprunning.shizuku-applied", "Shizuku applied", "Applied, undoable", FixState.Applied(Reading.Set("2147483647"), Reading.Set("false"), Snapshot(Reading.Set("32"), Reading.Unset))),
    shizuku("keeprunning.shizuku-applied-preset", "Shizuku applied (already set before)", "Applied, not undoable", FixState.Applied(Reading.Set("2147483647"), Reading.Set("false"), Snapshot(Reading.Set("2147483647"), Reading.Set("false")))),
    shizuku("keeprunning.shizuku-failed", "Shizuku failed", "Failed with message", FixState.Failed("Shizuku: binder died while running device_config (permission denied for user 2000 on this build)")),
)

private val devA = DeviceInfo("Pixel 8 Pro", "0.1.0", 1, "arm64-v8a", "13")
private val devB = DeviceInfo("Galaxy Tab S9 Ultra with a rather long name", "0.1.0", 1, "arm64-v8a", "13")
private val inv = Inventory(
    mapOf(Item.HOME to 2_100_000_000L, Item.DOTFILES to 4_000_000L, Item.SYSTEM_FULL to 1_450_000_000L, Item.PACKAGE_LIST to 0L, Item.ADDON_SETTINGS to 2_000L, Item.APP_SETTINGS to 1_000L),
    listOf("prayas/Downloads" to 900_000_000L, "prayas/projects" to 1_100_000_000L, "prayas/.cache" to 300_000_000L), mapOf(Sensitive.SSH to 12_000L, Sensitive.BROWSER to 180_000_000L),
)
private val plan = PlanSummary(2_104_000_000L, 2_100_000_000L, 48_211, "d3adbeef", "home,dotfiles", "home")

private fun migrate(id: String, title: String, board: String, fake: String, ui: MigrateUi, script: (suspend GalleryScript.() -> Unit)? = null) =
    GalleryScreen(id, "Move to another device", title, board, "migrate/MigrateScreens.kt", fake, script = script) {
        val c = remember { fakes.migrate(ui) }
        Box(Modifier.fillMaxSize().background(Ak.colors.bg), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) { MigrateFlow(c, {}, MigrateHooks({}, {}, {})) }
        }
    }

private fun migrateScreens(): List<GalleryScreen> {
    val s = Step.values().toList()
    fun err(kind: ErrorKind, t: String, b: String, needed: Long = 0, free: Long = 0) = MigrateUi(step = Step.Error, error = ErrorInfo(kind, t, b, needed, free))
    return listOf(
        migrate("migrate.role", "Choose role", "PhoneMigrateStates", "ChooseRole", MigrateUi()),
        migrate("migrate.send-waiting", "Send: waiting, code and QR", "PhoneMigrateSend", "SendWaiting, code 482 913, QR", MigrateUi(step = Step.SendWaiting, role = Role.Sender, code = "482913", qr = "androkern://pair?h=192.168.1.20&p=40123&f=ab12&n=cd34", address = "192.168.1.20:40123", secondsLeft = 97)),
        migrate("migrate.receive-entry", "Receive: enter code, devices found", "PhoneMigrateReceive", "ReceiveEntry with 2 discovered devices", MigrateUi(step = Step.ReceiveEntry, role = Role.Receiver, discovered = listOf(Found("a", "Pixel 8 Pro", "192.168.1.20", 40123), Found("b", "Galaxy Tab S9 Ultra with a rather long name", "192.168.1.31", 40555)))),
        migrate("migrate.receive-empty", "Receive: nothing found", "PhoneMigrateReceive", "ReceiveEntry, no devices", MigrateUi(step = Step.ReceiveEntry, role = Role.Receiver)),
        migrate("migrate.connecting", "Connecting", "PhoneMigrateStates", "Connecting, peer found", MigrateUi(step = Step.Connecting, role = Role.Sender, peer = devB)),
        migrate("migrate.confirm", "Compare words", "PhoneMigrateSend", "Confirm with four words", MigrateUi(step = Step.Confirm, role = Role.Sender, peer = devB, words = listOf("maple", "orbit", "canyon", "velvet"), notes = listOf("The other device has Debian 13 too."))),
        migrate("migrate.choose", "Sender: choose what to bring", "PhoneMigrateSend", "Choose with inventory", MigrateUi(step = Step.Choose, role = Role.Sender, peer = devB, inventory = inv, selection = Selection.default())),
        migrate("migrate.choose-loading", "Sender: inventory still loading", "PhoneMigrateSend", "Choose, inventory null", MigrateUi(step = Step.Choose, role = Role.Sender, peer = devB)),
        migrate("migrate.waiting-choice", "Receiver: waiting for the sender", "PhoneMigrateReceive", "WaitingForChoice", MigrateUi(step = Step.WaitingForChoice, role = Role.Receiver, peer = devA)),
        migrate("migrate.plan", "Receiver: plan to accept", "PhoneMigrateReceive", "PlanAsk with enough space", MigrateUi(step = Step.PlanAsk, role = Role.Receiver, peer = devA, plan = plan, space = Estimate.Space(2_300_000_000L, 9_000_000_000L))),
        migrate("migrate.plan-nospace", "Receiver: plan, not enough space", "PhoneMigrateStates", "PlanAsk, space short", MigrateUi(step = Step.PlanAsk, role = Role.Receiver, peer = devA, plan = plan, space = Estimate.Space(2_300_000_000L, 1_000_000_000L))),
        migrate("migrate.progress", "Transfer: progress", "PhoneMigrateSend", "41 %, 38 MB/s", MigrateUi(step = Step.Progress, role = Role.Sender, peer = devA, done = 860_000_000L, total = 2_100_000_000L, bytesPerSecond = 38_000_000L, startedMs = 1)),
        migrate("migrate.progress-paused", "Transfer: paused", "PhoneMigrateStates", "paused here and by peer", MigrateUi(step = Step.Progress, role = Role.Receiver, peer = devA, done = 860_000_000L, total = 2_100_000_000L, paused = true, peerPaused = true)),
        migrate("migrate.progress-unknown", "Transfer: no total yet", "PhoneMigrateStates", "total 0", MigrateUi(step = Step.Progress, role = Role.Receiver, peer = devA)),
        migrate("migrate.interrupted", "Transfer: connection lost, retrying", "PhoneMigrateStates", "Interrupted attempt 3", MigrateUi(step = Step.Interrupted, role = Role.Receiver, peer = devA, done = 860_000_000L, total = 2_100_000_000L, reconnectAttempt = 3)),
        migrate("migrate.done-send", "Done (sender)", "PhoneMigrateSend", "Done", MigrateUi(step = Step.Done, role = Role.Sender, peer = devB, done = 2_100_000_000L, total = 2_100_000_000L, startedMs = 1, finishedMs = 341_001)),
        migrate("migrate.done-receive", "Done (receiver) with kept files", "PhoneMigrateReceive", "Done, keptPrevious", MigrateUi(step = Step.Done, role = Role.Receiver, peer = devA, done = 2_100_000_000L, total = 2_100_000_000L, startedMs = 1, finishedMs = 341_001, keptPrevious = listOf("home.before-restore"))),
        migrate("migrate.error-code", "Error: wrong code", "PhoneMigrateStates", "Retry", err(ErrorKind.Retry, "That code is not right", "The code did not match. After 3 wrong tries the pairing locks, and a new code is needed. 2 tries left.")),
        migrate("migrate.error-expired", "Error: code expired", "PhoneMigrateStates", "NewCode", err(ErrorKind.NewCode, "The code expired", "Codes last 2 minutes so nobody can use an old one. Start again on the old device to get a new code.")),
        migrate("migrate.error-update", "Error: update the app", "PhoneMigrateStates", "UpdateApp", err(ErrorKind.UpdateApp, "Update the app on the new device first", "The other device has data version 3 and this app understands 2. Nothing was sent.")),
        migrate("migrate.error-nospace", "Error: not enough space", "PhoneMigrateStates", "NoSpace needed 3.1 GB free 1.0 GB", err(ErrorKind.NoSpace, "Not enough space on the new device", "The new device needs 2.1 GB more. Free some space, or send less: leave out the installed system and reinstall the package list instead, or skip some folders.", 3_100_000_000L, 1_000_000_000L)),
        migrate("migrate.error-network", "Error: connection lost", "PhoneMigrateStates", "Network", err(ErrorKind.Network, "Connection lost", "The other device stopped answering. Both devices must stay on the same Wi-Fi.")),
        migrate("migrate.error-other", "Error: something went wrong", "PhoneMigrateStates", "Other", err(ErrorKind.Other, "Something went wrong", "java.io.IOException: Broken pipe while writing /home/prayas/projects/some/very/long/path/that/never/breaks/because/it/has/no/spaces/at/all/file.bin")),
    )
}

fun flowScreens(): List<GalleryScreen> {
    val report = { f: Fakes -> f.reportWarn }
    fun outcome(id: String, title: String, fake: String, o: (Fakes) -> Startup.Outcome) =
        GalleryScreen(id, "Outcome screens", title, "PhoneStates", "home/OutcomeScreens.kt", fake) { OutcomeScreen(o(fakes), {}, {}, {}, {}) }
    return migrateScreens() + shizukuScreens() + listOf(
        outcome("outcome.safe-mode", "Safe mode", "SafeMode after 3 boots, WARN report") { Startup.Outcome.SafeMode(report(it), 3) },
        outcome("outcome.newer-data", "Data from a newer version", "TooOld(5, 3)") { Startup.Outcome.TooOld(5, 3) },
        outcome("outcome.failed", "Startup failed with report", "Failed with report") { Startup.Outcome.Failed("Could not open the data folder: EACCES (Permission denied)", it.reportFail) },
        outcome("outcome.failed-noreport", "Startup failed, no report", "Failed, report null") { Startup.Outcome.Failed("Could not open the data folder", null) },
    )
}

// ---------------------------------------------------------------------------------------------------------------- terminal chrome and desktop overlays

private fun tabBar(id: String, title: String, tabs: Int, selected: Int, keyboard: Boolean = false, wide: Boolean = false) =
    GalleryScreen(id, "Terminal chrome", title, if (wide) "TabletTerminalUI" else "PhoneTerminalUI", "terminal/TabBar.kt", "$tabs tab(s), keyboard note=$keyboard",
        configure = { if (keyboard) { it.keyboard = Configuration.KEYBOARD_QWERTY; it.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO } }) {
        val list = remember { fakes.tabs(tabs) }
        Column(Modifier.fillMaxSize()) {
            TabBar(list, list.getOrNull(selected)?.id ?: -1, {}, {}, {})
            Box(Modifier.weight(1f).fillMaxWidth().background(Ak.colors.term))
        }
    }

private fun keys(id: String, title: String, fake: String, mods: Modifiers.() -> Unit) =
    GalleryScreen(id, "Terminal chrome", title, "PhoneTerminalUI", "terminal/ExtraKeys.kt", fake) {
        val m = remember { Modifiers().apply(mods) }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Ak.colors.term))
            ExtraKeysRow(ExtraKeys.default, m, 0, {}, {})
        }
    }

private fun desktopMenu(id: String, title: String, fake: String, stats: String, script: (suspend GalleryScript.() -> Unit)?) =
    GalleryScreen(id, "Desktop overlays", title, "PhoneDesktopUI", "desktop/DesktopScreen.kt", fake, script = script) {
        Box(Modifier.fillMaxSize().background(Ak.colors.deep)) { DesktopMenu(stats, {}, {}, {}) }
    }

fun chromeScreens() = listOf(
    tabBar("terminal.tabs-none", "Tab bar: no tabs", 0, -1),
    tabBar("terminal.tabs-one", "Tab bar: one tab", 1, 0),
    tabBar("terminal.tabs-three", "Tab bar: three tabs", 3, 1),
    tabBar("terminal.tabs-many", "Tab bar: twelve tabs (scrolls)", 12, 11),
    tabBar("terminal.tabs-keyboard", "Tab bar: hardware keyboard note (tablet)", 2, 0, keyboard = true, wide = true),
    keys("terminal.extra-keys", "Extra keys: idle", "no modifiers") {},
    keys("terminal.extra-keys-latched", "Extra keys: CTRL latched, ALT locked", "ctrl on, alt locked") { ctrl = true; alt = true; altLocked = true },
    desktopMenu("desktop.menu-handle", "Desktop menu: closed (edge handle)", "handle only", "{\"fps\":58.2,\"windows\":3}", null),
    desktopMenu("desktop.menu-open", "Desktop menu: open with stats", "3 windows 58 fps", "{\"fps\":58.2,\"windows\":3}", { click("Desktop menu") }),
    desktopMenu("desktop.menu-nostats", "Desktop menu: open, no stats yet", "empty stats", "", { click("Desktop menu") }),
    desktopMenu("desktop.menu-gestures", "Desktop menu: gestures help", "help page", "{\"fps\":58.2,\"windows\":1}", { click("Desktop menu"); pause(); click("Gestures") }),
)
