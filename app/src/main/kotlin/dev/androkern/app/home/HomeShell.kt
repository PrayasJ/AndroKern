package dev.androkern.app.home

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.androkern.app.BuildInfo
import dev.androkern.app.desktop.DesktopControls
import dev.androkern.app.setup.AddonController
import dev.androkern.app.setup.BackupCard
import dev.androkern.app.setup.BackupController
import dev.androkern.app.terminal.GuestAccount
import dev.androkern.app.terminal.Tab
import dev.androkern.installer.Layout
import dev.androkern.installer.Report

/** The main screen once a Debian is installed: bottom bar on phones, left rail from 600 dp wide. */
@Composable
fun HomeShell(
    account: GuestAccount, debianVersion: String, report: Report, tabs: List<Tab>, layout: Layout,
    addon: AddonController, backup: BackupController,
    onOpenTerminal: () -> Unit, onOpenTab: (Tab) -> Unit, onCloseTab: (Tab) -> Unit, onNewSession: () -> Unit,
    onBackup: () -> Unit, onRestore: () -> Unit, onShareReport: () -> Unit,
    desktop: DesktopControls = DesktopControls(),
) {
    var dest by rememberSaveable { mutableStateOf(Dest.Home) }
    val cfg = LocalConfiguration.current
    // Rail (two-column home) only in landscape from 600 dp; a portrait tablet keeps the bottom bar and one column.
    val wide = useRail(cfg.screenWidthDp, cfg.screenHeightDp)
    val roomy = isRoomy(cfg.screenWidthDp)
    // Back from Sessions, Backups or Settings goes to Home (a settings page inside Settings handles its own back first).
    androidx.activity.compose.BackHandler(enabled = dest != Dest.Home) { dest = Dest.Home }
    val badge = mapOf(Dest.Sessions to tabs.size + if (desktop.active) 1 else 0)
    val body: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(if (roomy) 28.dp else 16.dp)) {
                when (dest) {
                    Dest.Home -> HomeScreen(account, debianVersion, report, tabs, addon, layout, wide, onOpenTerminal, onOpenTab, onOpenSessions = { dest = Dest.Sessions }, desktop = desktop, onBackup = onBackup, roomy = roomy)
                    Dest.Sessions -> SessionsTab(tabs, account, onOpenTab, onCloseTab, onNewSession, desktop, roomy = roomy)
                    Dest.Backups -> Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
                        BackupCard(backup, sessionsOpen = tabs.isNotEmpty(), onBackup = onBackup, onRestore = onRestore)
                        dev.androkern.app.migrate.MigrateCard(layout)
                    }
                    Dest.Settings -> SettingsTab(report, onShareReport, layout, debianVersion = debianVersion, roomy = roomy)
                }
            }
        }
    }
    if (wide) Row(Modifier.fillMaxSize().safeDrawingPadding()) {
        NavRail(dest, badge, railFooter(BuildInfo.versionName, dev.androkern.installer.Migrations.CURRENT_SCHEMA)) { dest = it }
        Box(Modifier.weight(1f)) { body() }
    } else Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.weight(1f)) { body() }
        BottomBar(dest, badge) { dest = it }
    }
}
