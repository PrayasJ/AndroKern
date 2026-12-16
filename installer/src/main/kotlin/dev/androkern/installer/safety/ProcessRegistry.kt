package dev.androkern.installer.safety

import dev.androkern.installer.AtomicFile
import dev.androkern.installer.Layout
import dev.androkern.installer.exec.Command
import java.io.File

/** One process as seen in /proc. [cmdline] is argv; [startTicks] distinguishes a process from a later one that reused its pid. */
data class ProcInfo(val pid: Int, val ppid: Int, val startTicks: Long, val cmdline: List<String>)

/** Seam over /proc and kill(2) so the sweep is unit tested without real processes. */
interface ProcessTable {
    fun list(): List<ProcInfo>
    fun signal(pid: Int, signal: Int)
}

/** Reads /proc (only processes of our own uid are visible on Android, which is all we ever want). [signaler] defaults to android.os.Process.sendSignal. */
class ProcFsTable(
    private val procDir: File = File("/proc"),
    private val signaler: (Int, Int) -> Unit = { pid, sig -> android.os.Process.sendSignal(pid, sig) },
) : ProcessTable {
    override fun list(): List<ProcInfo> = procDir.listFiles { f -> f.name.all { it.isDigit() } }.orEmpty().mapNotNull { read(it) }

    private fun read(dir: File): ProcInfo? = try {
        val stat = File(dir, "stat").readText()
        // "pid (comm) S ppid ..." where comm may contain spaces and parentheses: fields start after the LAST ')'.
        val rest = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
        val ppid = rest[1].toInt()
        val start = rest[19].toLong()
        val cmd = File(dir, "cmdline").readText().split('\u0000').filter { it.isNotEmpty() }
        ProcInfo(dir.name.toInt(), ppid, start, cmd)
    } catch (_: Exception) { null } // exited meanwhile, or not ours

    override fun signal(pid: Int, signal: Int) = signaler(pid, signal)
}

/**
 * Pid files for the processes we start in the guest, under `state/run/` (NOT `tmp/`: tmp is cleared at start, which is exactly
 * when the registry is needed). The guest launcher writes its own pid with `exec`, so the recorded pid is the proot process itself.
 *
 * Safety rules for killing anything (see [OrphanSweeper]): never ourselves or our ancestors, never pid <= 1; a process is
 * "ours" only if its command line contains this installation's root directory (proot's `-r <rootfs>` and binds do), so another
 * app, another install of AndroKern, or a reused pid never matches.
 */
class ProcessRegistry(private val layout: Layout) {
    val dir: File get() = File(layout.state, "run")

    fun pidFile(name: String): File { require(Regex("^[a-z0-9-]+$").matches(name)); return File(dir, "$name.pid") }

    /** Wraps [cmd] so the process records its own pid before it becomes [cmd] (`exec` keeps the pid). */
    fun wrap(name: String, cmd: Command): Command {
        dir.mkdirs()
        return cmd.copy(argv = listOf("/system/bin/sh", "-c", "echo \$\$ > \"\$1\" && shift && exec \"\$@\"", "sh", pidFile(name).path) + cmd.argv)
    }

    data class Entry(val name: String, val pid: Int)

    fun entries(): List<Entry> = dir.listFiles { f -> f.name.endsWith(".pid") }.orEmpty().mapNotNull { f ->
        val pid = AtomicFile.readTextOrNull(f)?.trim()?.toIntOrNull() ?: return@mapNotNull null
        Entry(f.name.removeSuffix(".pid"), pid)
    }.sortedBy { it.name }

    fun forget(name: String) { pidFile(name).delete() }

    /** Does this process belong to this installation? */
    fun isOurs(p: ProcInfo): Boolean = p.cmdline.any { it.contains(layout.root.absolutePath) }
}

/**
 * Finds and kills guest processes that outlived the app (the app was killed, so nobody waits for them any more).
 * A candidate is a process that is ours (see [ProcessRegistry.isOurs]) and is NOT a descendant of the current process,
 * plus every descendant of such a candidate (proot's tracees). Live sessions of this process are never touched, so this is
 * safe to run in a process that already has terminals.
 */
class OrphanSweeper(private val registry: ProcessRegistry, private val table: ProcessTable, private val myPid: Int) {
    data class Found(val pid: Int, val registered: String?, val cmd: String)

    fun find(): List<Found> {
        val all = table.list()
        val byPid = all.associateBy { it.pid }
        val children = all.groupBy { it.ppid }
        val protectedPids = HashSet<Int>().apply {            // us, our ancestors, and everything below us
            var p: ProcInfo? = byPid[myPid]; var guard = 0
            while (p != null && guard++ < 64) { add(p.pid); p = byPid[p.ppid] }
            val q = ArrayDeque<Int>().also { it.add(myPid) }
            while (q.isNotEmpty()) { val x = q.removeFirst(); for (c in children[x].orEmpty()) if (add(c.pid)) q.add(c.pid) }
        }
        val names = registry.entries().associate { it.pid to it.name }
        val roots = all.filter { it.pid > 1 && it.pid !in protectedPids && registry.isOurs(it) }
        val out = LinkedHashMap<Int, Found>()
        val q = ArrayDeque(roots)
        while (q.isNotEmpty()) {
            val p = q.removeFirst()
            if (p.pid <= 1 || p.pid in protectedPids || out.containsKey(p.pid)) continue
            out[p.pid] = Found(p.pid, names[p.pid], p.cmdline.firstOrNull()?.substringAfterLast('/') ?: "?")
            children[p.pid].orEmpty().forEach { q.add(it) }
        }
        return out.values.toList()
    }

    /** SIGTERM, wait up to [graceMs], SIGKILL what is left. Removes stale pid files. Returns what was found. */
    fun sweep(graceMs: Long = 1500, sleep: (Long) -> Unit = { Thread.sleep(it) }, now: () -> Long = System::currentTimeMillis): List<Found> {
        val found = find()
        for (f in found) table.signal(f.pid, SIGTERM)
        if (found.isNotEmpty()) {
            val deadline = now() + graceMs
            while (now() < deadline && stillAlive(found).isNotEmpty()) sleep(100)
            for (f in stillAlive(found)) table.signal(f.pid, SIGKILL)
        }
        // pid files whose process is gone (or was just killed) are stale
        val live = table.list().map { it.pid }.toSet()
        for (e in registry.entries()) if (e.pid !in live || found.any { it.pid == e.pid }) registry.forget(e.name)
        return found
    }

    /** Kills the registered processes of the session that is being stopped now (they are ours and live; used on stop). */
    fun killRegistered(graceMs: Long = 1500, sleep: (Long) -> Unit = { Thread.sleep(it) }, now: () -> Long = System::currentTimeMillis) {
        val all = table.list()
        val children = all.groupBy { it.ppid }
        val victims = LinkedHashSet<Int>()
        for (e in registry.entries()) {
            val p = all.firstOrNull { it.pid == e.pid } ?: continue
            if (p.pid <= 1 || p.pid == myPid || !registry.isOurs(p)) continue
            val q = ArrayDeque(listOf(p))
            while (q.isNotEmpty()) { val x = q.removeFirst(); if (victims.add(x.pid)) children[x.pid].orEmpty().forEach { q.add(it) } }
        }
        victims.forEach { table.signal(it, SIGTERM) }
        if (victims.isNotEmpty()) {
            val deadline = now() + graceMs
            while (now() < deadline && table.list().any { it.pid in victims }) sleep(100)
            table.list().filter { it.pid in victims }.forEach { table.signal(it.pid, SIGKILL) }
        }
        registry.entries().forEach { registry.forget(it.name) }
    }

    private fun stillAlive(found: List<Found>): List<Found> { val live = table.list().map { it.pid }.toSet(); return found.filter { it.pid in live } }

    companion object { const val SIGTERM = 15; const val SIGKILL = 9 }
}
