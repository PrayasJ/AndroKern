package dev.androkern.installer.files

import java.io.File

/**
 * Pure path helpers for everything that moves files between Android and the guest (import, export, the documents
 * provider). Names and relative paths that come from outside are never trusted: a hostile document provider, an
 * archive-like tree or another app talking to our provider can all hand us `..`, absolute paths, NULs or symlinks.
 */
object SafePath {
    const val MAX_NAME_BYTES = 255
    const val MAX_DEPTH = 64

    /**
     * Turns an arbitrary display name into one safe file name: keeps only the last path segment, drops control
     * characters and NUL, trims, refuses "", "." and "..", and caps the UTF-8 length (keeping the extension).
     * Returns null when nothing usable is left.
     */
    fun sanitizeName(raw: String): String? {
        var s = raw.substringAfterLast('/').substringAfterLast('\\')
        s = s.filter { it.code >= 0x20 && it.code != 0x7f && it != '\u0000' }.trim()
        if (s.isEmpty() || s == "." || s == "..") return null
        return capBytes(s)
    }

    private fun capBytes(s: String): String {
        if (s.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) return s
        val dot = s.lastIndexOf('.')
        val ext = if (dot > 0 && s.length - dot <= 16) s.substring(dot) else ""
        var base = s.substring(0, s.length - ext.length)
        while (base.isNotEmpty() && (base + ext).toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) base = base.dropLast(1)
        return if (base.isEmpty()) s.take(100) else base + ext
    }

    /**
     * Splits a relative path ("a/b/c.txt") into sanitized segments. Returns null when the path is absolute, contains
     * `..`, a NUL, an empty or "." segment that would hide a trick, or is deeper than [MAX_DEPTH].
     */
    fun segments(rel: String): List<String>? {
        if (rel.isEmpty() || rel.startsWith("/") || rel.startsWith("\\") || '\u0000' in rel) return null
        val parts = rel.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.size > MAX_DEPTH) return null
        val out = ArrayList<String>(parts.size)
        for (p in parts) {
            if (p == ".." || '\\' in p) return null
            out += sanitizeName(p) ?: return null
        }
        return out
    }

    /**
     * Resolves [rel] below [base] and proves the result stays inside [base], also after symlinks of the parts that
     * already exist. Returns null for anything that would escape (including a symlink pointing outside).
     */
    fun resolveInside(base: File, rel: String): File? {
        val canonBase = try { base.canonicalFile } catch (_: Exception) { return null }
        val parts = rel.split('/').filter { it.isNotEmpty() && it != "." }
        if (rel.startsWith("/") || '\u0000' in rel || parts.any { it == ".." }) return null
        var cur = canonBase
        for (p in parts) {
            cur = File(cur, p)
            // Check each existing step so a symlink in the middle cannot lead out.
            if (cur.exists() || java.nio.file.Files.isSymbolicLink(cur.toPath())) {
                val c = try { cur.canonicalFile } catch (_: Exception) { return null }
                if (!isInside(canonBase, c)) return null
                cur = c
            }
        }
        return if (isInside(canonBase, cur)) cur else null
    }

    fun isInside(canonBase: File, canonChild: File): Boolean {
        val b = canonBase.path.trimEnd('/')
        val c = canonChild.path
        return c == b || c.startsWith("$b/")
    }

    /**
     * A name not in [taken] (compared case-insensitively: shared storage on Android is case-insensitive, and a
     * Windows-style backup tree may have both). "photo.jpg" becomes "photo (1).jpg", "a.tar.gz" becomes "a (1).tar.gz".
     */
    fun uniqueName(name: String, taken: Set<String>): String {
        val low = taken.mapTo(HashSet()) { it.lowercase() }
        if (name.lowercase() !in low) return name
        val (base, ext) = splitExt(name)
        var i = 1
        while (true) {
            val cand = capBytes("$base ($i)$ext")
            if (cand.lowercase() !in low) return cand
            i++
        }
    }

    fun splitExt(name: String): Pair<String, String> {
        for (d in listOf(".tar.gz", ".tar.xz", ".tar.bz2", ".tar.zst")) if (name.lowercase().endsWith(d) && name.length > d.length) return name.dropLast(d.length) to name.takeLast(d.length)
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && name.length - dot <= 16) name.substring(0, dot) to name.substring(dot) else name to ""
    }
}
