package dev.androkern.installer

import java.io.File

/** A forward-only step from schema `to - 1` (or any lower) to `to`. It MUST be idempotent: a crash after it ran but before the new schema was saved re-runs it. */
class Migration(val to: Int, val name: String, val run: (Layout, MutableMap<String, String>) -> Unit)

class DowngradeRefusedException(val stored: Int, val supported: Int) :
    Exception("State schema $stored is newer than this build supports ($supported). Update the app; refusing to run so data is not damaged.")

class MigrationFailedException(val migration: String, cause: Throwable) :
    Exception("Migration '$migration' failed: ${cause.message}", cause)

object Migrations {
    /** The real migrations, in order. Schema 1 is the baseline created by the first run. */
    val all: List<Migration> = listOf(
        Migration(1, "baseline-layout") { layout, values ->
            layout.ensure()
            values.putIfAbsent("created", System.currentTimeMillis().toString())
        },
    )

    /** The schema this build writes. */
    val CURRENT_SCHEMA: Int get() = all.maxOf { it.to }
}

class MigrationRunner(
    private val layout: Layout,
    private val store: StateStore,
    private val journal: Journal,
    private val migrations: List<Migration> = Migrations.all,
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Test seam: called at every point where a process death would leave a distinct on-disk state
     * (`begin`, `before:<name>`, `ran:<name>` = migration done but schema not saved, `saved:<name>`, `end` = all saved, journal open).
     * The upgrade-matrix tests snapshot the data directory here and resume from each snapshot. Production passes nothing.
     */
    private val onPoint: (String) -> Unit = {},
) {
    init {
        require(migrations.map { it.to } == migrations.map { it.to }.sorted().distinct()) { "migrations must have strictly increasing targets" }
    }

    val supportedSchema: Int = migrations.maxOfOrNull { it.to } ?: 0

    sealed interface Result {
        data object UpToDate : Result
        data class Migrated(val from: Int, val to: Int, val backup: File?) : Result
    }

    /**
     * Brings stored state to [supportedSchema]. Refuses downgrades. Backs up the state file first, journals the
     * operation, saves the schema after each successful step so a failure leaves a consistent, resumable state.
     */
    fun run(): Result {
        layout.ensure()
        val state = store.load()
        if (state.schema > supportedSchema) throw DowngradeRefusedException(state.schema, supportedSchema)
        if (state.schema == supportedSchema) return Result.UpToDate

        val backup = backupState(state.schema)
        val opId = "migrate-${clock()}"
        journal.begin(opId, "migrate ${state.schema}->$supportedSchema")
        onPoint("begin")
        var current = state
        try {
            for (m in migrations.filter { it.to > state.schema }) {
                journal.step(opId, m.name)
                onPoint("before:${m.name}")
                val values = LinkedHashMap(current.values)
                try {
                    m.run(layout, values)
                } catch (t: Throwable) {
                    throw MigrationFailedException(m.name, t)
                }
                onPoint("ran:${m.name}")
                current = AppState(m.to, values)
                store.save(current)
                onPoint("saved:${m.name}")
            }
            onPoint("end")
            journal.commit(opId)
        } catch (t: Throwable) {
            journal.abort(opId, t.message ?: t.javaClass.simpleName)
            throw t
        }
        return Result.Migrated(state.schema, supportedSchema, backup)
    }

    private fun backupState(schema: Int): File? {
        if (!layout.stateFile.isFile) return null
        layout.backups.mkdirs()
        val dest = File(layout.backups, "state-schema$schema-${clock()}.properties")
        AtomicFile.write(dest, layout.stateFile.readBytes())
        // keep the 10 newest backups
        // Newest by the timestamp at the end of the name. (Sorting the names as text ranks "schema9" above "schema10" and
        // would delete the newest backups once the schema reaches two digits.)
        layout.backups.listFiles { f -> f.name.startsWith("state-schema") }
            ?.sortedByDescending { it.name.substringAfterLast('-').substringBefore('.').toLongOrNull() ?: 0L }
            ?.drop(10)?.forEach { it.delete() }
        return dest
    }
}
