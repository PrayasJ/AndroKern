package dev.androkern.installer.safety

import dev.androkern.installer.AtomicFile
import dev.androkern.installer.Layout
import java.io.File

/** One terminal tab to bring back: its title and the guest directory its shell was in. */
data class TabSnapshot(val title: String, val cwd: String)

/**
 * Terminal session restore, within hard limits: a PTY and its shell die with the app process, so nothing running in them
 * (vim, a build, an ssh login, shell history not yet flushed, scrollback) can come back. What CAN come back is the set of
 * tabs and the directory each was in, opened as fresh login shells. The snapshot is rewritten whenever the tab list changes
 * and is untrusted input at restore time (it is a file): paths are validated and only ever used as the directory a restored shell `cd`s into (quoted).
 */
object SessionSnapshot {
    const val MAX_TABS = 16
    private const val MAX_CWD = 1024
    private const val MAX_TITLE = 60

    fun encode(tabs: List<TabSnapshot>): String =
        tabs.take(MAX_TABS).joinToString("") { "${esc(it.title.take(MAX_TITLE))}\t${esc(it.cwd)}\n" }

    /** Tolerant: damaged lines are skipped, a cwd that is not a clean absolute guest path becomes null (the caller uses the home directory). */
    fun decode(text: String?): List<TabSnapshot> {
        if (text == null) return emptyList()
        return text.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 2) return@mapNotNull null
            val title = unesc(p[0]).filter { it >= ' ' }.take(MAX_TITLE).ifBlank { "shell" }
            TabSnapshot(title, cleanCwd(unesc(p[1])) ?: "")
        }.take(MAX_TABS)
    }

    /** Normalised absolute guest path without `..`, NUL or control characters, or null. */
    fun cleanCwd(raw: String): String? {
        if (raw.length > MAX_CWD || !raw.startsWith("/") || raw.any { it < ' ' }) return null
        val out = ArrayList<String>()
        for (seg in raw.split('/')) when (seg) { "", "." -> {}; ".." -> return null; else -> out += seg }
        return "/" + out.joinToString("/")
    }

    /** Maps a host path (what /proc/<pid>/cwd of a proot tracee shows) to the path the guest sees, or null if it is outside the guest. */
    fun toGuestPath(layout: Layout, user: String, hostPath: String): String? {
        val home = File(layout.home, user).path
        val rootfs = layout.rootfs.path
        return when {
            hostPath == home -> "/home/$user"
            hostPath.startsWith("$home/") -> "/home/$user" + hostPath.removePrefix(home)
            hostPath == rootfs -> "/"
            hostPath.startsWith("$rootfs/") -> hostPath.removePrefix(rootfs)
            else -> null
        }?.let { cleanCwd(it) }
    }

    private val shells = setOf("bash", "zsh", "sh", "dash", "fish", "ksh")

    /**
     * The guest directory of the shell running under [rootPid] (the proot process of a tab): the newest descendant that is a
     * shell, its cwd read through [readLink] (`/proc/<pid>/cwd`) and mapped to a guest path. Null when it cannot be found.
     */
    fun shellCwd(layout: Layout, user: String, table: ProcessTable, rootPid: Int, readLink: (Int) -> String?): String? {
        val all = table.list(); val kids = all.groupBy { it.ppid }
        val seen = HashSet<Int>(); val stack = ArrayDeque(listOf(rootPid)); val found = ArrayList<ProcInfo>()
        while (stack.isNotEmpty()) {
            val pid = stack.removeLast()
            for (c in kids[pid].orEmpty()) if (seen.add(c.pid)) { stack.add(c.pid); if (c.cmdline.firstOrNull()?.substringAfterLast('/')?.removePrefix("-") in shells) found += c }
        }
        val shell = found.maxByOrNull { it.startTicks } ?: return null
        return readLink(shell.pid)?.let { toGuestPath(layout, user, it) }
    }

    /** The directory to start in: the saved one if it still exists in the guest, else the home directory. */
    fun resolveCwd(layout: Layout, user: String, saved: String): String {
        val home = "/home/$user"
        val clean = cleanCwd(saved) ?: return home
        val host = when {
            clean == home || clean.startsWith("$home/") -> File(File(layout.home, user), clean.removePrefix(home).removePrefix("/"))
            else -> File(layout.rootfs, clean.removePrefix("/"))
        }
        return if (host.isDirectory) clean else home
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
    private fun unesc(s: String): String {
        val sb = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { when (s[i + 1]) { 't' -> sb.append('\t'); 'n' -> sb.append('\n'); else -> sb.append(s[i + 1]) }; i += 2 }
            else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}

class SessionSnapshotStore(private val layout: Layout) {
    private val file get() = File(layout.state, "sessions.txt")
    fun save(tabs: List<TabSnapshot>) { if (tabs.isEmpty()) clear() else AtomicFile.writeText(file, SessionSnapshot.encode(tabs)) }
    fun load(): List<TabSnapshot> = SessionSnapshot.decode(AtomicFile.readTextOrNull(file))
    fun clear() { file.delete() }
}
