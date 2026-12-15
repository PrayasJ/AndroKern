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
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.ProcessRunner
import java.io.File

/** Installs or removes the optional desktop add-on on a worker thread; progress is Compose state. */
class AddonController(context: Context, private val layout: Layout) {
    private val app = context.applicationContext
    private val catalog = Catalog { app.assets.open("catalog/$it").bufferedReader().readText() }
    val addon: Addon get() = catalog.guiXfce

    var installed by mutableStateOf(StateStore(layout).load().get("addon.${catalog.guiXfce.id}") == "done"); private set
    var phase: InstallPhase by mutableStateOf(InstallPhase.Idle); private set
    var stage: AddonStage? by mutableStateOf(null); private set
    var lastLine by mutableStateOf(""); private set
    var removing by mutableStateOf(false); private set

    val freeMb: Long get() = layout.root.usableSpace / (1024 * 1024)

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
            })
    }

    /** Rewrites the add-on's guest scripts when this app version carries newer ones (no package reinstall). */
    fun syncScripts() { Thread({ try { runner().syncFiles() } catch (_: Exception) {} }, "addon-sync").start() }

    private fun launch(isRemove: Boolean, work: (AddonRunner) -> Unit) {
        if (phase is InstallPhase.Running) return
        phase = InstallPhase.Running; removing = isRemove; stage = null; lastLine = ""
        Thread({
            try {
                val r = runner(); work(r)
                installed = r.isInstalled
                phase = InstallPhase.Done
            } catch (e: Throwable) {
                phase = InstallPhase.Failed(e.message ?: e.javaClass.simpleName)
            }
        }, "androkern-addon").start()
    }

    fun install() = launch(false) { it.install() }
    fun remove() = launch(true) { it.remove() }
    fun dismiss() { if (phase !is InstallPhase.Running) phase = InstallPhase.Idle }
}
