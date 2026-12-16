package dev.androkern.installer.files

import java.io.File

/**
 * Mapping between the documents provider's document ids and files, with the security rules in one pure, tested place.
 *
 * A document id is `<root>:<relative path>` (`home:`, `home:projects/a.txt`, `shared:notes.md`). The roots are fixed
 * directories chosen by the app; every resolved path must stay inside its root, also through symlinks (a symlink in
 * the guest home pointing at `/` would otherwise expose the app's private data). A few secret directories at the top
 * of the home are never exposed.
 */
object DocPaths {
    const val ROOT_HOME = "home"
    const val ROOT_SHARED = "shared"
    val ROOTS = listOf(ROOT_HOME, ROOT_SHARED)

    /** Top-level names of the home that stay invisible to other apps (keys and credentials). */
    val HIDDEN_AT_HOME_TOP = setOf(".ssh", ".gnupg", ".password-store", ".aws", ".kube", ".docker", ".netrc", ".pki", ".mozilla", ".androkern")

    data class Id(val root: String, val rel: String) {
        val isRoot: Boolean get() = rel.isEmpty()
        override fun toString() = "$root:$rel"
        fun child(name: String) = Id(root, if (rel.isEmpty()) name else "$rel/$name")
        val name: String get() = if (rel.isEmpty()) root else rel.substringAfterLast('/')
    }

    /** Parses and normalises a document id; null for anything malformed or containing traversal. */
    fun parse(documentId: String?): Id? {
        if (documentId == null || documentId.length > 4096 || '\u0000' in documentId) return null
        val root = documentId.substringBefore(':', "")
        if (root !in ROOTS || !documentId.contains(':')) return null
        val rel = documentId.substringAfter(':')
        if (rel.startsWith("/") || '\\' in rel) return null
        val parts = rel.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." } || parts.size > SafePath.MAX_DEPTH) return null
        if (root == ROOT_HOME && parts.isNotEmpty() && parts.first() in HIDDEN_AT_HOME_TOP) return null
        return Id(root, parts.joinToString("/"))
    }

    /** True when [name] directly below [parent] must be hidden from listings. */
    fun hidden(parent: Id, name: String): Boolean =
        (parent.root == ROOT_HOME && parent.isRoot && name in HIDDEN_AT_HOME_TOP) || name.contains('\u0000') || name.contains('/') || name.contains(".tmp-")

    /** The file for [id] under [rootDir], or null if it would leave the root. Existence is not required. */
    fun resolve(rootDir: File, id: Id): File? = if (id.isRoot) rootDir.canonicalFile else SafePath.resolveInside(rootDir, id.rel)

    /** A new child name for creating a document: safe, and unique among [existing]. Null if the requested name is unusable. */
    fun newChildName(requested: String, existing: Set<String>, parent: Id): String? {
        val n = SafePath.sanitizeName(requested) ?: return null
        if (hidden(parent, n)) return null
        return SafePath.uniqueName(n, existing)
    }

    /** `isChildDocument`: [child] is [parent] or lies below it. Pure string logic on normalised ids. */
    fun isChild(parent: Id, child: Id): Boolean =
        parent.root == child.root && (parent.isRoot || child.rel == parent.rel || child.rel.startsWith(parent.rel + "/"))
}
