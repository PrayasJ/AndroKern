package dev.androkern.installer

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * On-disk layout under the app's private files directory. The layers are independent so an app update can
 * replace one without touching the others:
 *
 *   runtime/<version>/   immutable shipped runtime (Mesa, helpers); `runtime/current` is an atomic symlink
 *   rootfs/              the Linux distribution; changed only by the guest's package manager and add-ons
 *   home/                the user's files, OUTSIDE the rootfs, bind-mounted at /home/<user>
 *   state/               versioned app state, journal, backups
 *   tmp/                 scratch (cleared at start)
 *   downloads/           partial and finished downloads (resumable; never cleared automatically)
 */
class Layout(val root: File) {
    val runtimeRoot = File(root, "runtime")
    val currentLink = File(runtimeRoot, "current")
    val rootfs = File(root, "rootfs")
    val home = File(root, "home")
    val state = File(root, "state")
    val tmp = File(root, "tmp")
    /** Survives restarts (unlike tmp), so interrupted downloads can resume. */
    val downloads = File(root, "downloads")
    val backups = File(state, "backups")
    val stateFile = File(state, "state.properties")
    val journalFile = File(state, "journal.log")

    fun runtimeDir(version: String) = File(runtimeRoot, version)

    fun ensure() {
        for (d in listOf(runtimeRoot, rootfs, home, state, tmp, backups, downloads)) {
            if (!d.isDirectory && !d.mkdirs()) throw java.io.IOException("cannot create $d")
        }
    }

    /** Version name the `current` link points to, or null if there is none or it dangles. */
    fun currentRuntimeVersion(): String? {
        val p = currentLink.toPath()
        if (!Files.isSymbolicLink(p)) return null
        val target = Files.readSymbolicLink(p).fileName?.toString() ?: return null
        return if (runtimeDir(target).isDirectory) target else null
    }

    /** Resolves the active runtime directory at every launch; never cache this across app updates. */
    fun currentRuntimeDir(): File? = currentRuntimeVersion()?.let { runtimeDir(it) }

    /** Points `current` at an already installed runtime version. Readers see the old or the new target, never none. */
    fun activateRuntime(version: String) {
        require(runtimeDir(version).isDirectory) { "runtime $version is not installed" }
        runtimeRoot.mkdirs()
        val tmpLink = File(runtimeRoot, ".current.tmp-${System.nanoTime()}")
        Files.createSymbolicLink(tmpLink.toPath(), java.nio.file.Paths.get(version))
        try {
            Files.move(tmpLink.toPath(), currentLink.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmpLink.delete()
        }
        AtomicFile.syncDir(runtimeRoot)
    }

    fun installedRuntimes(): List<String> =
        runtimeRoot.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != currentLink.name }?.map { it.name }?.sorted() ?: emptyList()

    /** Removes `.current.tmp-*` links a process death left between creating the link and renaming it over `current`. */
    fun cleanupStaleLinks(): Int {
        var n = 0
        runtimeRoot.listFiles { f -> f.name.startsWith(".current.tmp-") }?.forEach { if (it.delete()) n++ }
        return n
    }

    fun clearTmp() {
        tmp.listFiles()?.forEach { it.deleteRecursively() }
    }
}
