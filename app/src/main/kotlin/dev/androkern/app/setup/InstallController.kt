package dev.androkern.app.setup

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.installer.InstallEvents
import dev.androkern.installer.InstallPlan
import dev.androkern.installer.InstallRequest
import dev.androkern.installer.InstallRunner
import dev.androkern.installer.InstallStage
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.exec.ProcessRunner
import dev.androkern.installer.net.Downloader
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface InstallPhase {
    data object Idle : InstallPhase
    data object Running : InstallPhase
    data class Failed(val message: String) : InstallPhase
    data object Done : InstallPhase
}

/**
 * Runs the base install on a worker thread and exposes its progress as Compose state. The install itself is journaled and
 * resumable (see InstallRunner), so if the process is killed the next attempt continues from the last finished stage.
 */
class InstallController(context: Context, private val layout: Layout) {
    private val app = context.applicationContext
    private val cancelFlag = AtomicBoolean(false)

    var phase: InstallPhase by mutableStateOf(InstallPhase.Idle); private set
    var stage: InstallStage? by mutableStateOf(null); private set
    var bytesDone by mutableStateOf(0L); private set
    var bytesTotal by mutableStateOf(0L); private set
    var lastLine by mutableStateOf(""); private set
    val finished = mutableStateListOf<InstallStage>()

    /** Why the last run stopped, classified for the design's state screens (null unless [phase] is Failed). */
    var failure: InstallFailure? by mutableStateOf(null); private set
    /** The last lines of tool output, oldest first (the tablet layout shows them as the live log). */
    val log = mutableStateListOf<String>()
    /** What the user typed last, so a retry returns to the form filled in. The password is never kept. */
    var draftUser by mutableStateOf("")
    var draftShell by mutableStateOf(LoginShell.ZSH)
    /** Free bytes found when the run began, for the "1.8 GB free" detail of the first stage. */
    var freeBytesAtStart by mutableStateOf(0L); private set
    /** Uptime-based start of the current run, for the time-left estimate. */
    var startedAtMs by mutableStateOf(0L); private set
    /** Megabytes the base install needs on disk (from the catalog), for the form's size note and the welcome storage check. */
    val needMb: Int = runCatching { Catalog { app.assets.open("catalog/$it").bufferedReader().readText() }.debian.diskMb }.getOrDefault(450)
    val debianVersion: String = runCatching { Catalog { app.assets.open("catalog/$it").bufferedReader().readText() }.debian.version.substringBefore('.') }.getOrDefault("13")

    fun start(req: InstallRequest) {
        if (phase is InstallPhase.Running) { req.password.fill('\u0000'); return }
        cancelFlag.set(false); finished.clear(); stage = null; bytesDone = 0; bytesTotal = 0; lastLine = ""; log.clear(); failure = null
        draftUser = req.username; draftShell = req.shell
        freeBytesAtStart = layout.root.usableSpace; startedAtMs = android.os.SystemClock.elapsedRealtime()
        phase = InstallPhase.Running
        Thread({
            try {
                val catalog = Catalog { app.assets.open("catalog/$it").bufferedReader().readText() }
                layout.ensure()
                val store = StateStore(layout)
                val runner = InstallRunner(
                    layout, store, Journal(File(layout.state, "journal.log")),
                    InstallPlan(catalog.debian, catalog.zsh, catalog.bash, catalog.fonts),
                    File(app.applicationInfo.nativeLibraryDir), ProcessRunner(), Downloader(),
                    object : InstallEvents {
                        override fun stageStarted(stage: InstallStage) { this@InstallController.stage = stage; bytesDone = 0; bytesTotal = 0 }
                        override fun progress(stage: InstallStage, done: Long, total: Long) { bytesDone = done; bytesTotal = total }
                        override fun line(stage: InstallStage, text: String) { if (text.isNotBlank()) { lastLine = text.trim().take(160); log.add(lastLine); while (log.size > 60) log.removeAt(0) } }
                        override fun stageDone(stage: InstallStage) { finished.add(stage) }
                    },
                    cancelled = { cancelFlag.get() },
                )
                runner.run(req)
                phase = InstallPhase.Done
            } catch (e: Throwable) {
                failure = SetupModel.classify(e, bytesDone, bytesTotal, layout.root.usableSpace / (1024 * 1024))
                phase = InstallPhase.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                req.password.fill('\u0000')
            }
        }, "androkern-install").start()
    }

    fun cancel() { cancelFlag.set(true) }
    fun reset() { if (phase !is InstallPhase.Running) phase = InstallPhase.Idle }
}
