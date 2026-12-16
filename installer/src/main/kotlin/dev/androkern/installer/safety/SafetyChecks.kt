package dev.androkern.installer.safety

import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import java.io.File

/**
 * The doctor's Phase 7 checks: stale state, orphan processes, free space tiers, layer health, and the `tune` advice.
 * Everything is read-only; nothing here repairs, it tells the user (or the recovery code) what is wrong.
 */
object SafetyChecks {
    fun all(
        layout: Layout,
        store: StateStore,
        registry: ProcessRegistry,
        table: ProcessTable,
        myPid: Int,
        sessionActive: () -> Boolean = { false },
        nowMs: () -> Long = System::currentTimeMillis,
        failFreeBytes: Long = 64L * 1024 * 1024,
    ): List<Check> = listOf(
        staleSockets(layout, sessionActive),
        orphans(registry, table, myPid),
        lowStorage(layout, failFreeBytes),
        layers(layout, store),
        runtimeHealth(layout, store),
    ) + Tune.checks(layout, store, nowMs)

    fun staleSockets(layout: Layout, sessionActive: () -> Boolean) = Check {
        if (sessionActive()) return@Check CheckResult("stale-files", Status.OK, "a session is running (its sockets are live)")
        // The audio FIFO is created by the app itself and left in place between sessions; it is inert, not a leftover to warn about.
        val stale = StaleCleanup.find(layout).filter { it.name != "androkern-audio.pcm" }
        if (stale.isEmpty()) CheckResult("stale-files", Status.OK, "no stale sockets or locks")
        else CheckResult("stale-files", Status.WARN, "${stale.size} left over from a stopped session (${stale.take(4).joinToString { it.name }}); they are removed at the next desktop start")
    }

    fun orphans(registry: ProcessRegistry, table: ProcessTable, myPid: Int) = Check {
        val found = OrphanSweeper(registry, table, myPid).find()
        if (found.isEmpty()) CheckResult("orphan-processes", Status.OK, "none")
        else CheckResult("orphan-processes", Status.WARN, "${found.size} guest process(es) outlived the app (${found.take(4).joinToString { "${it.cmd}:${it.pid}" }}); they are stopped at the next desktop start")
    }

    fun lowStorage(layout: Layout, failBytes: Long) = Check {
        val free = layout.root.usableSpace
        if (free < failBytes) CheckResult("storage", Status.FAIL, "only ${free / (1024 * 1024)} MB free: installs, add-on repair and backups will refuse to start")
        else CheckResult("storage", Status.OK, "${free / (1024 * 1024)} MB free")
    }

    fun layers(layout: Layout, store: StateStore) = Check {
        val s = store.load()
        val marker = File(layout.rootfs, ".androkern-extracted").exists()
        val installed = s.get("install.base") == "done"
        val problems = ArrayList<String>(); val notes = ArrayList<String>()
        if (installed && !marker) problems += "base install is recorded but the rootfs is missing its completion marker"
        if (!installed && marker) notes += "the rootfs is unpacked but the base install did not finish (it resumes from the setup screen)"
        if (installed && !File(layout.rootfs, "usr/bin/bash").exists()) problems += "the rootfs has no /usr/bin/bash"
        if (installed && s.get("account.user")?.let { File(layout.home, it).isDirectory } == false) notes += "the home directory of the account is missing"
        File(layout.root, "home.restoring").takeIf { it.exists() }?.let { notes += "an unfinished restore left home.restoring (safe to delete)" }
        File(layout.root, "home.before-restore").takeIf { it.exists() }?.let { notes += "the home from before the last restore is still kept (home.before-restore)" }
        File(layout.rootfs, "opt").listFiles { f -> f.name.startsWith(".") && f.name.endsWith(".staging") }?.takeIf { it.isNotEmpty() }?.let { notes += "a GPU package update was cut off (it is cleaned up at the next update)" }
        layout.downloads.listFiles { f -> f.name.endsWith(".part") }?.takeIf { it.isNotEmpty() }?.let { p -> notes += "${p.size} partial download(s), ${p.sumOf { it.length() } / (1024 * 1024)} MB (they resume)" }
        when {
            problems.isNotEmpty() -> CheckResult("layers", Status.FAIL, problems.joinToString("; "))
            notes.isNotEmpty() -> CheckResult("layers", Status.WARN, notes.joinToString("; "))
            else -> CheckResult("layers", Status.OK, "rootfs, home, state consistent")
        }
    }

    fun runtimeHealth(layout: Layout, store: StateStore) = Check {
        val s = store.load()
        val link = layout.currentLink
        val dangling = java.nio.file.Files.isSymbolicLink(link.toPath()) && layout.currentRuntimeVersion() == null
        val pending = s.get(RuntimeLayers.PENDING)
        val rolled = s.get(RuntimeLayers.ROLLED_BACK)
        when {
            dangling -> CheckResult("runtime-layer", Status.FAIL, "the current runtime link points at a missing version")
            rolled != null -> CheckResult("runtime-layer", Status.WARN, "runtime $rolled failed and was rolled back; it will not be activated again")
            pending != null -> CheckResult("runtime-layer", Status.WARN, "runtime $pending is new and not yet confirmed healthy")
            else -> CheckResult("runtime-layer", Status.OK, layout.currentRuntimeVersion()?.let { "current $it" } ?: "none installed")
        }
    }
}
