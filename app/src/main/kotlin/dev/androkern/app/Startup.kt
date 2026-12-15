package dev.androkern.app

import android.content.Context
import dev.androkern.installer.AtomicFile
import dev.androkern.installer.BootGuard
import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.CoreChecks
import dev.androkern.installer.Doctor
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
class Startup(context: Context) {
    private val appContext = context.applicationContext
    val layout = Layout(appContext.filesDir)
    val store = StateStore(layout)
    val journal = Journal(layout.journalFile)
    private val runner = MigrationRunner(layout, store, journal)
    private val guard = BootGuard(store)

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
            // Count this start BEFORE doing anything risky; markHealthy() clears it once we proved we are fine.
            // (Done after the schema check so a too-old build never writes to newer state.)
            val stored = try { store.load() } catch (e: dev.androkern.installer.CorruptStateException) {
                return Outcome.Failed("State file is corrupt: ${e.message}", null)
            }
            if (stored.schema > runner.supportedSchema) return Outcome.TooOld(stored.schema, runner.supportedSchema)

            val boot = guard.begin()
            AtomicFile.cleanupTemps(layout.state)
            layout.clearTmp()
            if (!boot.safeMode) runner.run()
            val report = Doctor(CoreChecks.all(layout, store, journal, runner.supportedSchema) + androidChecks()).run()
            if (boot.safeMode) Outcome.SafeMode(report, boot.attempts)
            else {
                if (report.healthy) guard.markHealthy()
                Outcome.Ready(report, boot.attempts)
            }
        } catch (e: DowngradeRefusedException) {
            Outcome.TooOld(e.stored, e.supported)
        } catch (e: MigrationFailedException) {
            Outcome.Failed(e.message ?: "migration failed", null)
        } catch (t: Throwable) {
            Outcome.Failed("${t.javaClass.simpleName}: ${t.message}", null)
        }
    }

    fun leaveSafeMode() = guard.leaveSafeMode()

    /** Checks that need Android: the shipped native libraries we execute later (proot, compositor). Added to as phases land. */
    private fun androidChecks(): List<Check> = listOf(
        Check {
            val dir = File(appContext.applicationInfo.nativeLibraryDir)
            val names = dir.list()?.sorted().orEmpty()
            if (names.isEmpty()) CheckResult("native-libs", Status.WARN, "no native libraries bundled yet (${dir.path})")
            else CheckResult("native-libs", Status.OK, names.joinToString())
        },
    )
}
