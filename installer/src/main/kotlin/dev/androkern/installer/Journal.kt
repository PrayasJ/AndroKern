package dev.androkern.installer

import java.io.File

/**
 * Append-only journal of multi-step operations (install, migration, add-on setup, backup).
 * An operation that began but never committed was interrupted (crash, kill, power loss); the next start
 * finds it with [incomplete] and resumes or rolls it back. Each line is fsynced.
 *
 * Line format (tab separated, fields escaped): `<epochMillis> <kind> <opId> <name>` where kind is
 * BEGIN, STEP, COMMIT or ABORT.
 */
class Journal(private val file: File) {
    enum class Kind { BEGIN, STEP, COMMIT, ABORT }

    data class Entry(val time: Long, val kind: Kind, val opId: String, val name: String)

    data class Operation(val opId: String, val name: String, val steps: List<String>)

    @Synchronized
    private fun append(kind: Kind, opId: String, name: String) {
        file.absoluteFile.parentFile.mkdirs()
        val line = "${System.currentTimeMillis()}\t${kind.name}\t${esc(opId)}\t${esc(name)}\n"
        java.io.FileOutputStream(file, true).use { out ->
            out.write(line.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
    }

    fun begin(opId: String, name: String) = append(Kind.BEGIN, opId, name)
    fun step(opId: String, step: String) = append(Kind.STEP, opId, step)
    fun commit(opId: String) = append(Kind.COMMIT, opId, "")
    fun abort(opId: String, reason: String) = append(Kind.ABORT, opId, reason)

    /** Entries in file order. Corrupt or truncated trailing lines (a crash mid-append) are ignored. */
    fun entries(): List<Entry> {
        if (!file.isFile) return emptyList()
        val text = file.readText(Charsets.UTF_8)
        // Only newline-terminated lines are complete; a cut-off last line can still have the right number of fields.
        val complete = if (text.endsWith("\n")) text else text.substring(0, text.lastIndexOf('\n') + 1)
        return complete.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 4) return@mapNotNull null
            val t = p[0].toLongOrNull() ?: return@mapNotNull null
            val k = Kind.values().firstOrNull { it.name == p[1] } ?: return@mapNotNull null
            Entry(t, k, unesc(p[2]), unesc(p[3]))
        }
    }

    /** Operations that began and have neither committed nor aborted, with the steps they completed. */
    fun incomplete(): List<Operation> {
        val open = LinkedHashMap<String, Pair<String, MutableList<String>>>()
        for (e in entries()) when (e.kind) {
            Kind.BEGIN -> open[e.opId] = e.name to mutableListOf()
            Kind.STEP -> open[e.opId]?.second?.add(e.name)
            Kind.COMMIT, Kind.ABORT -> open.remove(e.opId)
        }
        return open.map { (id, v) -> Operation(id, v.first, v.second) }
    }

    /** Keeps the file small: drops everything about finished operations. Call only when [incomplete] was handled. */
    fun compact() {
        val open = incomplete().map { it.opId }.toSet()
        val keep = entries().filter { it.opId in open }
        val text = keep.joinToString("") { "${it.time}\t${it.kind.name}\t${esc(it.opId)}\t${esc(it.name)}\n" }
        AtomicFile.writeText(file, text)
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
    private fun unesc(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) { 't' -> sb.append('\t'); 'n' -> sb.append('\n'); else -> sb.append(s[i + 1]) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}
