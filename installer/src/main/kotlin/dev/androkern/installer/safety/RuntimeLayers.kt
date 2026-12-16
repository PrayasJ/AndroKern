package dev.androkern.installer.safety

import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import java.io.File
import java.io.IOException

/**
 * Update and rollback of the immutable runtime layer (`runtime/<version>/`, `runtime/current` is an atomic symlink).
 *
 * An update installs the new version next to the old one (staging directory, one rename), then activates it. Activation
 * is recorded BEFORE the link moves (`runtime.previous`, `runtime.pending`), so a death at any point leaves either the old
 * runtime active (nothing to undo) or the new one active with its predecessor known. A version stays "pending" until the
 * app proved itself healthy ([confirm]); if the crash-loop detector enters safe mode while one is pending, [rollback]
 * points `current` back at the previous version. A version that was rolled back is remembered as bad and is not offered again.
 */
class RuntimeLayers(private val layout: Layout, private val store: StateStore) {
    val pending: String? get() = store.load().get(PENDING)
    val previous: String? get() = store.load().get(PREVIOUS)
    val bad: Set<String> get() = store.load().get(BAD)?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    private fun staging(version: String) = File(layout.runtimeRoot, ".staging-$version")

    /** Installs [version] into `runtime/<version>` through a staging directory. [populate] fills the directory; it may be killed at any point. */
    fun install(version: String, populate: (File) -> Unit) {
        requireSafeVersion(version)
        layout.runtimeRoot.mkdirs()
        val dest = layout.runtimeDir(version)
        if (dest.isDirectory) return
        val stage = staging(version)
        stage.deleteRecursively(); stage.mkdirs()
        try { populate(stage) } catch (t: Throwable) { stage.deleteRecursively(); throw t }
        if (!stage.renameTo(dest)) { stage.deleteRecursively(); throw IOException("could not move runtime $version into place") }
    }

    /** Leftover staging directories from a killed install; safe to delete, they were never visible as a runtime. */
    fun cleanupStaging(): Int {
        var n = 0
        layout.runtimeRoot.listFiles { f -> f.name.startsWith(".staging-") }?.forEach { if (it.deleteRecursively()) n++ }
        return n
    }

    /** Makes [version] current and pending. Refuses a version that was rolled back before. */
    fun activate(version: String) {
        requireSafeVersion(version)
        require(layout.runtimeDir(version).isDirectory) { "runtime $version is not installed" }
        require(version !in bad) { "runtime $version failed before and was rolled back" }
        val cur = layout.currentRuntimeVersion()
        if (cur == version) return
        store.update { s -> s.with(PREVIOUS, cur).with(PENDING, version) }
        layout.activateRuntime(version)
    }

    /** The app stayed up and healthy with the pending runtime: it is now the known-good one. */
    fun confirm() {
        if (pending == null) return
        store.update { it.with(PENDING, null) }
    }

    /**
     * Returns to the previous runtime if one is pending (or [force]d). Result is the version now current, or null when there
     * was nothing to roll back to. Idempotent: calling it again after a completed rollback does nothing.
     */
    fun rollback(force: Boolean = false): String? {
        val s = store.load()
        val pend = s.get(PENDING)
        if (pend == null && !force) return null
        val prev = s.get(PREVIOUS)?.takeIf { layout.runtimeDir(it).isDirectory } ?: return null
        val failed = pend ?: layout.currentRuntimeVersion()
        store.update { st ->
            var n = st.with(PENDING, null).with(ROLLED_BACK, failed)
            if (failed != null) n = n.with(BAD, (bad + failed).sorted().joinToString(","))
            n
        }
        layout.activateRuntime(prev)
        return prev
    }

    /** Keeps the current and previous runtimes and removes the rest (never while a version is pending and unconfirmed). */
    fun prune(): List<String> {
        if (pending != null) return emptyList()
        val keep = setOfNotNull(layout.currentRuntimeVersion(), previous)
        val gone = layout.installedRuntimes().filter { it !in keep }
        gone.forEach { layout.runtimeDir(it).deleteRecursively() }
        return gone
    }

    private fun requireSafeVersion(v: String) = require(Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$").matches(v)) { "bad runtime version" }

    companion object {
        const val PENDING = "runtime.pending"
        const val PREVIOUS = "runtime.previous"
        const val BAD = "runtime.bad"
        const val ROLLED_BACK = "runtime.rolledBack"
    }
}
