package dev.androkern.installer.safety

import dev.androkern.installer.AtomicFile
import dev.androkern.installer.BootGuard
import dev.androkern.installer.Check
import dev.androkern.installer.CoreChecks
import dev.androkern.installer.CorruptStateException
import dev.androkern.installer.Doctor
import dev.androkern.installer.DowngradeRefusedException
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.Migration
import dev.androkern.installer.MigrationFailedException
import dev.androkern.installer.MigrationRunner
import dev.androkern.installer.Migrations
import dev.androkern.installer.Report
import dev.androkern.installer.StateStore
import java.io.File

/**
 * The platform-independent startup sequence (the app's `Startup` is a thin wrapper that adds Android checks and logging):
 *
 *  1. read state; a corrupt file or a schema NEWER than this build stops here with NO write of any kind
 *     (no directories created, no boot counter, no temp cleanup, no migration): [Outcome.TooNew] carries what the recovery UI
 *     can offer (state backups, whether a home exists to export);
 *  2. layout, stale temp files and links, runtime staging leftovers, scratch directory;
 *  3. crash-loop counter; interrupted journal operations are closed (their work is state-driven and resumes by itself);
 *  4. safe mode (3 unhealthy starts in a row): no migration, no sessions; a runtime that was activated but never confirmed is rolled back;
 *  5. migrations (journaled, resumable, idempotent), then the doctor.
 *
 * It does NOT mark the start healthy: the app calls [markHealthy] once it has stayed up (see [BootGuard]); a crash after
 * startup but before that counts towards safe mode.
 */
class StartupCore(
    private val layout: Layout,
    private val store: StateStore,
    private val journal: Journal,
    private val migrations: List<Migration> = Migrations.all,
    private val extraChecks: () -> List<Check> = { emptyList() },
    private val log: (level: Char, tag: String, msg: String) -> Unit = { _, _, _ -> },
    private val bootThreshold: Int = 3,
    private val onMigrationPoint: (String) -> Unit = {},
    /** Platform recovery run once the start is allowed to write (not for newer/corrupt state): orphan guest processes. Must not throw. */
    private val recover: () -> Unit = {},
) {
    private val runner = MigrationRunner(layout, store, journal, migrations, onPoint = onMigrationPoint)
    private val guard = BootGuard(store, bootThreshold)
    private val runtimes = RuntimeLayers(layout, store)
    val supportedSchema: Int get() = runner.supportedSchema

    sealed interface Outcome {
        data class Ready(val report: Report, val bootAttempts: Int, val recovered: List<String>) : Outcome
        data class SafeMode(val report: Report, val bootAttempts: Int, val rolledBackRuntime: String?, val recovered: List<String>) : Outcome
        data class TooNew(val stored: Int, val supported: Int, val stateBackups: List<File>, val homeExists: Boolean) : Outcome
        data class Corrupt(val message: String, val stateBackups: List<File>) : Outcome
        data class MigrationFailed(val message: String, val bootAttempts: Int) : Outcome
    }

    fun run(): Outcome {
        val stored = try { store.load() } catch (e: CorruptStateException) {
            log('E', "startup", "state file is corrupt: ${e.message}")
            return Outcome.Corrupt(e.message ?: "unreadable", listBackups())
        }
        if (stored.schema > supportedSchema) {
            log('W', "startup", "state schema ${stored.schema} is newer than supported $supportedSchema; refusing to run")
            return tooNew(stored.schema)
        }

        layout.ensure()
        AtomicFile.cleanupTemps(layout.state)
        layout.cleanupStaleLinks()
        runtimes.cleanupStaging()
        layout.clearTmp()

        val boot = guard.begin()
        log('I', "startup", "boot attempt ${boot.attempts}, safeMode=${boot.safeMode}")
        val recovered = closeInterrupted()
        try { recover() } catch (t: Throwable) { log('W', "recover", "${t.javaClass.simpleName}: ${t.message}") }

        if (boot.safeMode) {
            val back = try { runtimes.rollback() } catch (t: Throwable) { log('E', "runtime", "rollback failed: ${t.message}"); null }
            if (back != null) log('W', "runtime", "rolled back to runtime $back")
            return Outcome.SafeMode(doctor(), boot.attempts, back, recovered)
        }

        try {
            val r = runner.run()
            if (r is MigrationRunner.Result.Migrated) log('I', "migrate", "schema ${r.from} -> ${r.to}")
        } catch (e: DowngradeRefusedException) {
            return tooNew(e.stored)
        } catch (e: MigrationFailedException) {
            log('E', "migrate", "failed: ${e.message}")
            return Outcome.MigrationFailed(e.message ?: "migration failed", boot.attempts)
        }
        val report = doctor()
        log('I', "doctor", "worst=${report.worst}")
        return Outcome.Ready(report, boot.attempts, recovered)
    }

    /** The app stayed up: reset the crash counter and accept a pending runtime as known good. */
    fun markHealthy() { guard.markHealthy(); runtimes.confirm() }

    fun leaveSafeMode() = guard.leaveSafeMode()

    private fun doctor(): Report = Doctor(CoreChecks.all(layout, store, journal, supportedSchema) + extraChecks()).run()

    private fun tooNew(stored: Int) = Outcome.TooNew(stored, supportedSchema, listBackups(), layout.home.isDirectoryWithContent())

    private fun File.isDirectoryWithContent() = isDirectory && !list().isNullOrEmpty()

    private fun listBackups(): List<File> = layout.backups.listFiles { f -> f.name.startsWith("state-schema") }.orEmpty().sortedBy { it.name }

    /**
     * Operations that began and never finished were interrupted by a death of the process. Installs, add-on steps and
     * migrations are state-driven (finished stages are recorded in the state, every stage is idempotent), so there is nothing to
     * replay here: the entry is closed with an ABORT so it does not warn forever, and reported once. A backup or restore that
     * was cut off is reported the same way (restore swaps directories atomically, so `home/` is whole or untouched).
     */
    private fun closeInterrupted(): List<String> {
        val open = journal.incomplete()
        if (open.isEmpty()) return emptyList()
        val names = open.map { "${it.name} (${it.steps.size} steps done)" }
        for (op in open) journal.abort(op.opId, "interrupted: process ended before it finished")
        journal.compact()
        log('W', "journal", "closed interrupted operations: ${names.joinToString()}")
        return names
    }
}
