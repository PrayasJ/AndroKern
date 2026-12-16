package dev.androkern.installer

import dev.androkern.installer.catalog.GpuComponent
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.net.DownloadException
import dev.androkern.installer.net.Downloader
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

enum class GpuStage(val title: String) {
    PREFLIGHT("Checking space"), DOWNLOAD("Downloading"), EXTRACT("Unpacking"), SWAP("Switching over"), FINALIZE("Finishing"),
}

interface GpuEvents {
    fun stageStarted(stage: GpuStage) {}
    fun progress(done: Long, total: Long) {}
    fun line(text: String) {}
}

open class GpuException(message: String) : Exception(message)

/** The release asset is not published (yet): a normal, explainable state, so it gets its own type and message. */
class GpuAssetMissingException(url: String) :
    GpuException("The GPU package is not published yet ($url). The desktop keeps working with software rendering; try again later.")

/**
 * Installs, updates and removes the private Mesa (Turnip + Zink) under `/opt/androkern-gpu` in the guest.
 *
 * Download (resumable, sha256 + size verified) -> unpack into a staging directory next to the target -> check the package
 * (VERSION names the catalog version, the Vulkan ICD and libraries are there) -> swap: the old directory becomes
 * `<dir>.prev`, the new one takes its place with one rename; if the check of the swapped-in tree fails the old one is
 * put back. A kill between the two renames leaves `<dir>.prev` only, which [recover] puts back. State
 * `component.<id>=<version>` is written last. `home/` and the add-on's packages are never touched.
 *
 * [urlOverride] (developer setting, debug builds only) replaces the catalog URL with a file:, http: or https: URL and skips the
 * pinned checksum, because a locally built package cannot match it; the VERSION check still applies.
 */
class GpuComponentRunner(
    private val layout: Layout,
    private val store: StateStore,
    private val journal: Journal,
    private val component: GpuComponent,
    private val nativeLibDir: File,
    private val runner: CommandRunner,
    private val downloader: Downloader = Downloader(),
    private val events: GpuEvents = object : GpuEvents {},
    private val freeBytes: () -> Long = { layout.root.usableSpace },
    private val cancelled: () -> Boolean = { false },
    private val urlOverride: String? = null,
) {
    private val key = "component.${component.id}"
    private val target get() = File(layout.rootfs, component.extractRel)
    private val prev get() = File(target.path + ".prev")
    private val staging get() = File(layout.rootfs, "opt/.${component.id}.staging")
    private val tarball get() = File(layout.downloads, "${component.id}-${component.version}.tar.gz")

    val installedVersion: String? get() = store.load().get(key)
    val isInstalled: Boolean get() = installedVersion != null
    /** An installed older (or different) version than the catalog's. */
    val needsUpdate: Boolean get() = installedVersion?.let { it != component.version } ?: false
    private val addonInstalled: Boolean get() = store.load().get("addon.${component.requires}") == "done"

    /** Puts the previous version back if an interrupted swap left no current one. Cheap; call at startup and before installing. */
    fun recover() {
        if (!target.exists() && prev.exists()) Files.move(prev.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        if (staging.exists()) deleteTree(staging)
    }

    fun install() {
        if (!addonInstalled) throw GpuException("Set up the desktop first.")
        store.requireWritable()
        recover()
        if (installedVersion == component.version && packageProblem(target) == null) return
        val op = "gpu-install-${component.id}-${System.currentTimeMillis()}"
        journal.begin(op, "install ${component.id} ${component.version}")
        try {
            events.stageStarted(GpuStage.PREFLIGHT)
            val needMb = component.size / (1024 * 1024) + 2L * component.diskMb + 64
            val haveMb = freeBytes() / (1024 * 1024)
            if (haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)

            events.stageStarted(GpuStage.DOWNLOAD); journal.step(op, GpuStage.DOWNLOAD.name)
            fetch()

            events.stageStarted(GpuStage.EXTRACT); journal.step(op, GpuStage.EXTRACT.name)
            deleteTree(staging); staging.mkdirs()
            val r = runner.run(Proot.extract(nativeLibDir, layout, tarball, staging), timeoutSec = 900) { events.line(it) }
            if (!r.ok) throw GpuException("unpacking failed (exit ${r.exitCode}): ${r.output.takeLast(300)}")
            val fresh = File(staging, component.extractRel)
            packageProblem(fresh)?.let { throw GpuException("The downloaded package is not usable: $it") }

            events.stageStarted(GpuStage.SWAP); journal.step(op, GpuStage.SWAP.name)
            swapIn(fresh)

            events.stageStarted(GpuStage.FINALIZE); journal.step(op, GpuStage.FINALIZE.name)
            store.update { it.with(key, component.version) }
            deleteTree(prev); deleteTree(staging); tarball.delete()
            journal.commit(op)
        } catch (e: Throwable) {
            deleteTree(staging)
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    /** Removes the GPU stack (and any kept previous version). The desktop falls back to software rendering. */
    fun remove() {
        if (!isInstalled && !target.exists() && !prev.exists()) return
        val op = "gpu-remove-${component.id}-${System.currentTimeMillis()}"
        journal.begin(op, "remove ${component.id}")
        try {
            deleteTree(target); deleteTree(prev); deleteTree(staging); tarball.delete()
            store.update { it.with(key, null) }
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    private fun fetch() {
        tarball.parentFile!!.mkdirs()
        val o = urlOverride
        if (o != null) { fetchUnverified(o); return }
        try {
            downloader.download(component.url, tarball, component.sha256, component.size,
                progress = { d, t -> events.progress(d, t) }, cancelled = cancelled)
        } catch (e: DownloadException) {
            if (e.message?.startsWith("HTTP 404") == true) throw GpuAssetMissingException(component.url)
            throw e
        }
    }

    private fun fetchUnverified(url: String) {
        if (!(url.startsWith("file:") || url.startsWith("http:") || url.startsWith("https:"))) throw GpuException("unsupported override URL: $url")
        val part = File(tarball.path + ".part")
        try {
            val c = URL(url).openConnection()
            val total = c.contentLengthLong
            c.getInputStream().use { input -> part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    if (cancelled()) throw GpuException("cancelled")
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n; events.progress(done, total)
                }
            } }
        } catch (e: IOException) {
            part.delete(); throw GpuException("could not fetch $url: ${e.message}")
        }
        Files.move(part.toPath(), tarball.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** What is wrong with the package directory [dir], or null when it looks right. */
    private fun packageProblem(dir: File): String? {
        val version = File(dir, "VERSION")
        if (!version.isFile) return "no VERSION file"
        if (component.version !in version.readText()) return "VERSION says '${version.readText().trim()}', expected ${component.version}"
        if (!File(dir, "share/vulkan/icd.d").isDirectory || File(dir, "share/vulkan/icd.d").list().isNullOrEmpty()) return "no Vulkan ICD"
        if (!File(dir, "lib").isDirectory || File(dir, "lib").list().isNullOrEmpty()) return "no libraries"
        return null
    }

    private fun swapIn(fresh: File) {
        deleteTree(prev)
        val hadOld = target.exists()
        if (hadOld) Files.move(target.toPath(), prev.toPath(), StandardCopyOption.ATOMIC_MOVE)
        try {
            Files.move(fresh.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            packageProblem(target)?.let { throw GpuException("The new package failed its check after the switch: $it") }
        } catch (e: Throwable) {
            deleteTree(target)
            if (hadOld) Files.move(prev.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            throw if (e is GpuException) e else GpuException("could not switch to the new package: ${e.message}")
        }
    }

    /** Deletes a tree without following symbolic links (the package is full of them). */
    private fun deleteTree(f: File) {
        val p: Path = f.toPath()
        if (!Files.exists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(p, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { Files.delete(dir); return FileVisitResult.CONTINUE }
        })
    }
}
