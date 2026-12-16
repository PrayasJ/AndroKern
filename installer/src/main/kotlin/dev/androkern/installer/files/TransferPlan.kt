package dev.androkern.installer.files

/** One thing found at the source of an import or export. [rel] is relative to the chosen source root ("dir/sub/file.txt"). */
data class SourceEntry(val rel: String, val isDir: Boolean, val size: Long, val isSymlink: Boolean = false)

data class PlanItem(val srcRel: String, val destRel: String, val isDir: Boolean, val size: Long)

enum class SkipReason { UNSAFE_PATH, SYMLINK, TOO_DEEP }

data class Skipped(val reason: SkipReason, val count: Int)

/**
 * The result of planning. [error] is non-null when the copy must not start (not enough space, too many entries).
 * Skipped entries are only counted by reason: their names are not kept, so nothing about the user's files leaks into
 * logs or reports.
 */
data class TransferPlan(val items: List<PlanItem>, val skipped: List<Skipped>, val totalBytes: Long, val error: String? = null) {
    val fileCount: Int get() = items.count { !it.isDir }
    val ok: Boolean get() = error == null
}

/**
 * Pure planning for import (Android to guest home) and export (guest home to Android). No I/O, so every rule is
 * unit tested: path sanitising against traversal, never following or recreating symlinks, name collisions
 * (never overwrite; the top-level name is made unique, nested duplicates differing only by case are renamed), and
 * the free-space check with a safety margin.
 */
object TransferPlanner {
    const val MAX_ENTRIES = 200_000
    /** Always leave this much free besides the data itself (the guest and the app need room to work). */
    const val RESERVE_BYTES = 64L * 1024 * 1024

    /**
     * @param topName name the copied tree gets at the destination (a chosen folder's or file's display name), made safe and unique here
     * @param taken names already present in the destination directory
     * @param freeBytes free space at the destination, or null when unknown (SAF providers do not say); then only the entry limit applies
     */
    fun plan(entries: List<SourceEntry>, topName: String, taken: Set<String>, freeBytes: Long?, singleFile: Boolean = false): TransferPlan {
        if (entries.size > MAX_ENTRIES) return TransferPlan(emptyList(), emptyList(), 0, "Too many items (more than $MAX_ENTRIES). Copy a smaller folder.")
        val top = SafePath.sanitizeName(topName) ?: "item"
        val destTop = SafePath.uniqueName(top, taken)
        val skip = LinkedHashMap<SkipReason, Int>()
        fun skip(r: SkipReason) { skip[r] = (skip[r] ?: 0) + 1 }
        if (singleFile) {
            // One file: its source rel is "" (the file itself), the destination is just the unique name.
            val f = entries.firstOrNull() ?: return TransferPlan(emptyList(), emptyList(), 0, "Nothing to copy.")
            if (f.isSymlink || f.isDir) return TransferPlan(emptyList(), listOf(Skipped(SkipReason.SYMLINK, 1)), 0, "Symbolic links and folders cannot be copied as a single file.")
            val size = f.size.coerceAtLeast(0)
            val err = if (freeBytes != null && size + RESERVE_BYTES > freeBytes) "Not enough free space: need about ${mb(size + RESERVE_BYTES)} MB, ${mb(freeBytes.coerceAtLeast(0))} MB free." else null
            return TransferPlan(listOf(PlanItem("", destTop, false, size)), emptyList(), size, err)
        }

        val items = ArrayList<PlanItem>()
        val seen = HashSet<String>() // destination paths (lowercase) already used, to catch case-only duplicates
        val renamed = HashMap<String, String>() // lower-case source dir path -> destination dir path (after renames)
        items += PlanItem("", destTop, true, 0); seen += destTop.lowercase()

        // Parents before children so renamed directories are known when their children arrive.
        for (e in entries.sortedBy { it.rel.count { ch -> ch == '/' } }) {
            if (e.isSymlink) { skip(SkipReason.SYMLINK); continue }
            val segs = SafePath.segments(e.rel)
            if (segs == null) { skip(if (e.rel.split('/').size > SafePath.MAX_DEPTH) SkipReason.TOO_DEEP else SkipReason.UNSAFE_PATH); continue }
            val parentSrc = segs.dropLast(1).joinToString("/")
            val parentDest = if (parentSrc.isEmpty()) destTop else renamed[parentSrc.lowercase()]
            if (parentDest == null) { skip(SkipReason.UNSAFE_PATH); continue } // orphan: its parent was skipped
            val leaf = segs.last()
            val destRel = "$parentDest/$leaf"
            var finalRel = destRel
            if (!seen.add(destRel.lowercase())) {
                // Same name (ignoring case) already planned in this folder: rename instead of overwriting.
                val siblings = seen.filter { it.substringBeforeLast('/', "") == parentDest.lowercase() }.map { it.substringAfterLast('/') }.toSet()
                finalRel = "$parentDest/${SafePath.uniqueName(leaf, siblings)}"
                seen += finalRel.lowercase()
            }
            if (e.isDir) renamed[segs.joinToString("/").lowercase()] = finalRel
            items += PlanItem(e.rel, finalRel, e.isDir, if (e.isDir) 0 else e.size.coerceAtLeast(0))
        }
        val total = items.sumOf { it.size }
        val err = if (freeBytes != null && total + RESERVE_BYTES > freeBytes)
            "Not enough free space: need about ${mb(total + RESERVE_BYTES)} MB, ${mb(freeBytes.coerceAtLeast(0))} MB free." else null
        return TransferPlan(items, skip.map { Skipped(it.key, it.value) }, total, err)
    }

    private fun mb(b: Long) = (b + 999_999) / 1_000_000

    fun describeSkipped(s: List<Skipped>): String = s.joinToString("; ") {
        "${it.count} " + when (it.reason) {
            SkipReason.UNSAFE_PATH -> "with an unsafe path"
            SkipReason.SYMLINK -> "symbolic link(s) (never copied)"
            SkipReason.TOO_DEEP -> "too deeply nested"
        } + " skipped"
    }
}
