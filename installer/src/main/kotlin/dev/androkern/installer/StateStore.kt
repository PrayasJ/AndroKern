package dev.androkern.installer

import java.io.File

/**
 * App state: a schema version plus string key/values. Kept in a plain text file (`key=value`, sorted,
 * `\` escapes) written atomically. Unknown keys are preserved across versions, so an older build that
 * reads newer state (it refuses to, see [MigrationRunner]) or a newer build reading older state never drops data.
 */
data class AppState(val schema: Int = 0, val values: Map<String, String> = emptyMap()) {
    fun get(key: String): String? = values[key]
    fun with(key: String, value: String?): AppState =
        copy(values = if (value == null) values - key else values + (key to value))
    fun withSchema(s: Int) = copy(schema = s)
    fun int(key: String, default: Int = 0): Int = values[key]?.toIntOrNull() ?: default
    fun long(key: String, default: Long = 0): Long = values[key]?.toLongOrNull() ?: default
    fun bool(key: String, default: Boolean = false): Boolean = values[key]?.toBooleanStrictOrNull() ?: default

    companion object {
        const val SCHEMA_KEY = "schema"
    }
}

/**
 * [maxWritableSchema] is the downgrade guard: a store made with [forApp] (the app's shared store) refuses to WRITE state
 * whose schema is newer than this build understands, so even code that forgot to check cannot damage data a newer
 * build wrote. Reading stays allowed (the recovery UI reads it).
 */
class StateStore(private val file: File, private val maxWritableSchema: Int = Int.MAX_VALUE) {
    constructor(layout: Layout) : this(layout.stateFile)

    companion object {
        /** The store the app and its runners share: refuses to write state that a newer build produced. */
        fun forApp(layout: Layout, supportedSchema: Int = Migrations.CURRENT_SCHEMA) = StateStore(layout.stateFile, supportedSchema)
    }

    /** Throws [DowngradeRefusedException] when the stored schema is newer than this build supports. Call before starting multi-step writes. */
    fun requireWritable(supported: Int = minOf(maxWritableSchema, Migrations.CURRENT_SCHEMA)) {
        val s = load()
        if (s.schema > supported) throw DowngradeRefusedException(s.schema, supported)
    }

    /** Missing file means a fresh install (schema 0). A present but unparsable file is an error, never silently reset. */
    fun load(): AppState {
        val text = AtomicFile.readTextOrNull(file) ?: return AppState()
        val map = LinkedHashMap<String, String>()
        for ((i, raw) in text.lines().withIndex()) {
            if (raw.isBlank() || raw.startsWith("#")) continue
            val eq = raw.indexOf('=')
            if (eq <= 0) throw CorruptStateException("line ${i + 1} of $file is not key=value")
            map[unesc(raw.substring(0, eq))] = unesc(raw.substring(eq + 1))
        }
        val schema = map.remove(AppState.SCHEMA_KEY)?.toIntOrNull() ?: throw CorruptStateException("no valid schema in $file")
        return AppState(schema, map)
    }

    fun save(state: AppState) {
        if (state.schema > maxWritableSchema) throw DowngradeRefusedException(state.schema, maxWritableSchema)
        val sb = StringBuilder("# AndroKern state. Do not edit while the app runs.\n")
        sb.append(AppState.SCHEMA_KEY).append('=').append(state.schema).append('\n')
        for (k in state.values.keys.sorted()) sb.append(esc(k)).append('=').append(esc(state.values.getValue(k))).append('\n')
        AtomicFile.writeText(file, sb.toString())
    }

    /** Read-modify-write helper. Not safe against another process writing concurrently; the app has one writer. */
    @Synchronized
    fun update(f: (AppState) -> AppState): AppState {
        val s = f(load())
        save(s)
        return s
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("=", "\\e")
    private fun unesc(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) { 'n' -> sb.append('\n'); 'e' -> sb.append('='); else -> sb.append(s[i + 1]) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}

class CorruptStateException(message: String) : Exception(message)
