package dev.androkern.app.setup

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.installer.AddonEvents
import dev.androkern.installer.AddonRunner
import dev.androkern.installer.AddonStage
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.Addon
import dev.androkern.installer.catalog.App
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.ProcessRunner
import java.io.File

/** Installs or removes the optional desktop add-on and its apps (browsers, editors) on a worker thread; progress is Compose state. */
class AddonController(context: Context, private val layout: Layout) {
    private val app = context.applicationContext
    private val catalog = Catalog { app.assets.open("catalog/$it").bufferedReader().readText() }
    val addon: Addon get() = catalog.guiXfce

    /** Every optional app the catalog offers, in display order. */
    val apps: List<App> get() = catalog.apps

    var installed by mutableStateOf(StateStore(layout).load().get("addon.${catalog.guiXfce.id}") == "done"); private set
    var phase: InstallPhase by mutableStateOf(InstallPhase.Idle); private set
    var stage: AddonStage? by mutableStateOf(null); private set
    var lastLine by mutableStateOf(""); private set
    var removing by mutableStateOf(false); private set
    /** True while an app is being added or removed (not the whole desktop). */
    var changingApps by mutableStateOf(false); private set
    /** Download progress of the running job's tarball app, 0..1, or null when there is nothing to measure. */
    var progress by mutableStateOf<Float?>(null); private set
    /** Whether the running job has a download stage (a tarball app such as Zed is part of it). */
    var hasAppDownload by mutableStateOf(false); private set

    val freeMb: Long get() = layout.root.usableSpace / (1024 * 1024)

    /** The optional GPU stack (private Mesa) that goes on top of the desktop; it has its own install, update and removal. */
    val gpu = GpuController(app, layout, catalog)

    /** The apps that are installed (or, before the desktop exists, none). */
    var selected by mutableStateOf<Set<String>>(emptySet()); private set

    /** Packages (and app versions) a newer catalog asks for that this install does not have (empty when up to date). */
    var missing by mutableStateOf<List<String>>(emptyList()); private set
    /** True when [missing] is only "unknown" (an install from before the package list was recorded). */
    var repairUnverified by mutableStateOf(false); private set
    var repairing by mutableStateOf(false); private set
    val needsRepair: Boolean get() = installed && missing.isNotEmpty()

    init { refreshRepair() }

    private fun refreshRepair() {
        try {
            val r = runner()
            missing = r.missingPackages() + r.staleTarballApps().map { it.name }
            repairUnverified = r.repairIsUnverified()
            selected = if (r.isInstalled) r.selectedApps() else emptySet()
        } catch (_: Exception) {}
    }

    private fun runner(): AddonRunner {
        val store = StateStore(layout)
        val shell = if (store.load().get("account.shell") == "zsh") catalog.zsh else catalog.bash
        // Everything the base system and the user's shell installed stays when the add-on is removed.
        val keep = (catalog.debian.packages + shell.packages).toSet()
        return AddonRunner(layout, store, Journal(File(layout.state, "journal.log")), addon, keep,
            File(app.applicationInfo.nativeLibraryDir), ProcessRunner(),
            object : AddonEvents {
                override fun stageStarted(stage: AddonStage) { this@AddonController.stage = stage }
                override fun line(text: String) { if (text.isNotBlank()) lastLine = text.trim().take(160) }
                override fun progress(done: Long, total: Long) { this@AddonController.progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null }
            }, apps = catalog.apps)
    }

    /** Rewrites the add-on's guest scripts when this app version carries newer ones (no package reinstall). */
    fun syncScripts() { Thread({ try { runner().syncFiles() } catch (_: Exception) {} }, "addon-sync").start() }

    private fun launch(isRemove: Boolean, isRepair: Boolean = false, isApps: Boolean = false, download: Boolean = false, work: (AddonRunner) -> Unit) {
        if (phase is InstallPhase.Running) return
        phase = InstallPhase.Running; removing = isRemove; repairing = isRepair; changingApps = isApps; hasAppDownload = download
        stage = null; lastLine = ""; progress = null
        Thread({
            try {
                val r = runner(); work(r)
                installed = r.isInstalled
                refreshRepair()
                phase = InstallPhase.Done
            } catch (e: Throwable) {
                phase = InstallPhase.Failed(e.message ?: e.javaClass.simpleName)
            }
        }, "androkern-addon").start()
    }

    /** Sets up the desktop with [chosen] apps (default: Firefox, as before the choice existed). */
    fun install(chosen: Set<String> = AddonRunner.DEFAULT_APPS) = launch(false, download = AppChoices.hasDownload(apps, chosen)) { it.install(chosen) }
    /** Releases the Look Studio packages and downloads first (the home directory is never touched), then removes the add-on. */
    fun remove() = launch(true) { r ->
        val latch = java.util.concurrent.CountDownLatch(1)
        runCatching { dev.androkern.app.setup.look.LookControllers.get(app, layout).removeAllForAddonRemoval { latch.countDown() } }.onFailure { latch.countDown() }
        latch.await(20, java.util.concurrent.TimeUnit.MINUTES)
        r.remove()
    }
    /** Installs the packages a newer app version added to the desktop (only those, and only for the chosen apps), then refreshes the scripts. */
    fun repair() = launch(false, isRepair = true) { it.repair() }
    /** Makes the installed apps exactly [desired]: installs the new ones, removes the dropped ones. The user's home is never touched. */
    fun applyApps(desired: Set<String>) = launch(false, isApps = true, download = AppChoices.hasDownload(apps, desired - selected)) { it.setApps(desired) }
    fun dismiss() { if (phase !is InstallPhase.Running) phase = InstallPhase.Idle }
}
