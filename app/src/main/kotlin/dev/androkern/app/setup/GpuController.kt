package dev.androkern.app.setup

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.installer.GpuAssetMissingException
import dev.androkern.installer.GpuComponentRunner
import dev.androkern.installer.GpuEvents
import dev.androkern.installer.GpuStage
import dev.androkern.installer.InsufficientSpaceException
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.catalog.GpuComponent
import dev.androkern.installer.exec.ProcessRunner
import dev.androkern.installer.net.Downloader
import java.io.File

/**
 * Installs, updates and removes the private GPU stack (Mesa Turnip + Zink) on a worker thread; progress is Compose state.
 *
 * Developer override (debug builds only): put a file:, http: or https: URL in `<data root>/state/gpu-url.override` to
 * install a locally built package instead of the release asset (the pinned checksum is skipped for it).
 */
class GpuController(context: Context, private val layout: Layout, catalog: Catalog) {
    private val app = context.applicationContext
    val component: GpuComponent = catalog.gpuMesa

    var installedVersion by mutableStateOf<String?>(null); private set
    var phase: InstallPhase by mutableStateOf(InstallPhase.Idle); private set
    var stage: GpuStage? by mutableStateOf(null); private set
    var bytesDone by mutableStateOf(0L); private set
    var bytesTotal by mutableStateOf(0L); private set
    var lastLine by mutableStateOf(""); private set
    var removing by mutableStateOf(false); private set

    val installed: Boolean get() = installedVersion != null
    val needsUpdate: Boolean get() = installedVersion?.let { it != component.version } ?: false
    val freeMb: Long get() = layout.root.usableSpace / (1024 * 1024)
    val downloadMb: Long get() = (component.size + (1 shl 20) - 1) / (1 shl 20)
    val enoughSpace: Boolean get() = freeMb >= component.size / (1024 * 1024) + 2L * component.diskMb + 64
    /** True when a developer override URL is in effect (shown so a test build is never mistaken for the real package). */
    val overridden: Boolean get() = overrideUrl() != null

    init { refresh() }

    private fun refresh() { installedVersion = runner().installedVersion }

    private fun overrideUrl(): String? {
        if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        return File(layout.state, "gpu-url.override").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun runner() = GpuComponentRunner(
        layout, StateStore(layout), Journal(File(layout.state, "journal.log")), component,
        File(app.applicationInfo.nativeLibraryDir), ProcessRunner(), Downloader(),
        object : GpuEvents {
            override fun stageStarted(stage: GpuStage) { this@GpuController.stage = stage; bytesDone = 0; bytesTotal = 0 }
            override fun progress(done: Long, total: Long) { bytesDone = done; bytesTotal = total }
            override fun line(text: String) { if (text.isNotBlank()) lastLine = text.trim().take(160) }
        },
        urlOverride = overrideUrl(),
    )

    /** Puts the previous version back if an interrupted switch left none. Safe to call at any time. */
    fun recover() { Thread({ try { runner().recover(); refresh() } catch (_: Exception) {} }, "gpu-recover").start() }

    private fun launch(isRemove: Boolean, work: (GpuComponentRunner) -> Unit) {
        if (phase is InstallPhase.Running) return
        phase = InstallPhase.Running; removing = isRemove; stage = null; lastLine = ""; bytesDone = 0; bytesTotal = 0
        Thread({
            try {
                val r = runner(); work(r)
                refresh()
                phase = InstallPhase.Done
            } catch (e: GpuAssetMissingException) {
                phase = InstallPhase.Failed(e.message ?: "The GPU package is not published yet.")
            } catch (e: InsufficientSpaceException) {
                phase = InstallPhase.Failed(e.message ?: "Not enough free space.")
            } catch (e: Throwable) {
                phase = InstallPhase.Failed(e.message ?: e.javaClass.simpleName)
            }
        }, "androkern-gpu").start()
    }

    fun install() = launch(false) { it.install() }
    fun remove() = launch(true) { it.remove() }
    fun dismiss() { if (phase !is InstallPhase.Running) phase = InstallPhase.Idle }
}
