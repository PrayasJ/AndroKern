package dev.androkern.app

import android.content.Context
import dev.androkern.installer.AtomicFile
import dev.androkern.installer.BootGuard
import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.CoreChecks
import dev.androkern.installer.BugReport
import dev.androkern.installer.Doctor
import dev.androkern.installer.LogStore
import dev.androkern.installer.DowngradeRefusedException
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.MigrationFailedException
import dev.androkern.installer.MigrationRunner
import dev.androkern.installer.Report
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import java.io.File

/** Everything the app does before it shows any UI that could touch user data: layout, migrations, boot guard, doctor. */
class Startup(context: Context, root: File = context.applicationContext.filesDir) {
    private val appContext = context.applicationContext
    val layout = Layout(root)
    val store = StateStore.forApp(layout)
    val journal = Journal(layout.journalFile)
    private val runner = MigrationRunner(layout, store, journal)
    private val guard = BootGuard(store)
    val log = LogStore(File(layout.state, "logs"), sink = { level, tag, msg ->
        when (level) { 'E' -> android.util.Log.e("AndroKern", "$tag: $msg"); 'W' -> android.util.Log.w("AndroKern", "$tag: $msg"); else -> android.util.Log.i("AndroKern", "$tag: $msg") }
    })

    /** Text the user may share when something is wrong. Generated on demand, never sent automatically. */
    fun bugReport(report: Report?): String = BugReport.build(
        mapOf(
            "app" to "${BuildInfo.versionName} (${BuildInfo.versionCode})",
            "device" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "android" to "${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})",
            "abi" to android.os.Build.SUPPORTED_ABIS.joinToString(),
        ),
        report, runCatching { store.load() }.getOrNull(), log.tail(),
    )

    sealed interface Outcome {
        data class Ready(val report: Report, val bootAttempts: Int) : Outcome
        data class SafeMode(val report: Report, val bootAttempts: Int) : Outcome
        /** A newer build wrote this data: do nothing, tell the user to update the app. */
        data class TooOld(val stored: Int, val supported: Int) : Outcome
        data class Failed(val message: String, val report: Report?) : Outcome
    }

    fun run(): Outcome {
        return try {
            layout.ensure()
            log.i("startup", "begin")
            // Count this start BEFORE doing anything risky; markHealthy() clears it once we proved we are fine.
            // (Done after the schema check so a too-old build never writes to newer state.)
            val stored = try { store.load() } catch (e: dev.androkern.installer.CorruptStateException) {
                return Outcome.Failed("State file is corrupt: ${e.message}", null)
            }
            if (stored.schema > runner.supportedSchema) {
                log.w("startup", "state schema ${stored.schema} is newer than supported ${runner.supportedSchema}; refusing to run")
                return Outcome.TooOld(stored.schema, runner.supportedSchema)
            }

            val boot = guard.begin()
            AtomicFile.cleanupTemps(layout.state)
            layout.clearTmp()
            log.i("startup", "boot attempt ${boot.attempts}, safeMode=${boot.safeMode}")
            if (!boot.safeMode) {
                val r = runner.run()
                if (r is MigrationRunner.Result.Migrated) log.i("migrate", "schema ${r.from} -> ${r.to}")
            }
            val report = Doctor(CoreChecks.all(layout, store, journal, runner.supportedSchema) + androidChecks() + filesChecks()).run()
            log.i("doctor", "worst=${report.worst} ${report.results.filter { it.status != Status.OK }.joinToString { it.name + ':' + it.status }}")
            if (boot.safeMode) Outcome.SafeMode(report, boot.attempts)
            else {
                if (report.healthy) guard.markHealthy()
                Outcome.Ready(report, boot.attempts)
            }
        } catch (e: DowngradeRefusedException) {
            Outcome.TooOld(e.stored, e.supported)
        } catch (e: MigrationFailedException) {
            log.e("migrate", "failed", e)
            Outcome.Failed(e.message ?: "migration failed", null)
        } catch (t: Throwable) {
            log.e("startup", "failed", t)
            Outcome.Failed("${t.javaClass.simpleName}: ${t.message}", null)
        }
    }

    fun leaveSafeMode() = guard.leaveSafeMode()

    private fun filesChecks(): List<Check> = dev.androkern.installer.files.FilesChecks.checks(
        { dev.androkern.app.files.FilesAccess.sharedDir(appContext) },
        { dev.androkern.app.files.FilesAccess.allFilesGranted() },
        { runCatching { dev.androkern.app.files.FilesSettings(store).allFilesWanted }.getOrDefault(false) },
    )

    /** Checks that need Android: the native libraries we ship and execute. Added to as phases land. */
    private fun androidChecks(): List<Check> = listOf(
        Check {
            val proot = File(appContext.applicationInfo.nativeLibraryDir, "libproot.so")
            if (!proot.isFile) return@Check CheckResult("proot", Status.WARN, "libproot.so is not bundled in this build")
            val p = ProcessBuilder(proot.path, "--version").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return@Check CheckResult("proot", Status.FAIL, "timed out") }
            if (p.exitValue() == 0) CheckResult("proot", Status.OK, out.lineSequence().firstOrNull { Regex("""\d+\.\d+\.\d+""").containsMatchIn(it) }?.trim() ?: "runs")
            else CheckResult("proot", Status.FAIL, "exit ${p.exitValue()}: ${out.take(120)}")
        },
        Check {
            if (!CompositorBridge.load()) CheckResult("compositor-lib", Status.WARN, "libandrokern_compositor.so is not bundled in this build")
            else CheckResult("compositor-lib", Status.OK, "version ${CompositorBridge.nativeVersion()}")
        },
    )
}
