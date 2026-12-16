package dev.androkern.installer.safety

import dev.androkern.installer.Layout
import dev.androkern.installer.guest.DesktopSession
import java.io.File
import java.nio.file.Files

/**
 * Removes the leftovers a killed session leaves in the shared runtime directory (`rootfs/tmp/xdg`, the compositor socket dir)
 * and in the guest's `/tmp`, which would otherwise make the next start fail ("address in use", "server already running",
 * a FIFO nobody reads). Call it only when NO session is active: it deletes the live compositor socket too.
 *
 * Only fixed names are touched; symlinks are removed as links (never followed); a directory under one of these names is
 * left alone and reported (something unexpected put it there).
 */
object StaleCleanup {
    private val xdgPatterns = listOf(
        Regex("^wayland-\\d+$"), Regex("^wayland-\\d+\\.lock$"),
        Regex("^${Regex.escape("androkern-open.sock")}$"), Regex("^${Regex.escape("androkern-audio.pcm")}$"),
        Regex("^xwm-ready$"),
    )
    private val xTmpPatterns = listOf(Regex("^\\.X\\d+-lock$"))
    private val xSockets = Regex("^X\\d+$")

    data class Report(val removed: List<String>, val skipped: List<String>)

    /** What would be removed (names relative to the rootfs), without touching anything. Used by doctor. */
    fun find(layout: Layout): List<File> {
        val out = ArrayList<File>()
        DesktopSession.socketDir(layout).listFiles().orEmpty().filter { f -> xdgPatterns.any { it.matches(f.name) } }.forEach { out += it }
        val tmp = File(layout.rootfs, "tmp")
        tmp.listFiles().orEmpty().filter { f -> xTmpPatterns.any { it.matches(f.name) } }.forEach { out += it }
        File(tmp, ".X11-unix").listFiles().orEmpty().filter { xSockets.matches(it.name) }.forEach { out += it }
        return out
    }

    fun run(layout: Layout): Report {
        val removed = ArrayList<String>(); val skipped = ArrayList<String>()
        for (f in find(layout)) {
            val rel = f.relativeTo(layout.rootfs).path
            if (Files.isDirectory(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) { skipped += rel; continue }
            if (f.delete()) removed += rel else skipped += rel
        }
        return Report(removed, skipped)
    }
}
