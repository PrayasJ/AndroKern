package dev.androkern.installer.look

import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.exec.Command
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.net.Downloader
import java.io.File

/** A guest that understands just enough of the Look Studio's scripts to leave on disk what the real tools would (archives, dpkg records, unpacked themes). */
class FakeLookGuest(val layout: Layout) : CommandRunner {
    val rootScripts = mutableListOf<String>()
    val userCalls = mutableListOf<String>()
    var aptFailure: String? = null            // output of a failing download step
    var sessionLive = true
    var restart: String? = null
    var warn: String? = null
    /** Called with a label before every guest command (kill injection freezes the data directory here). */
    var before: (String) -> Unit = {}
    val released = mutableListOf<String>()
    private val status get() = File(layout.rootfs, "var/lib/dpkg/status")
    private val archives get() = File(layout.rootfs, "var/cache/apt/archives")

    private fun pkgsOf(script: String, prefix: String): List<String> =
        script.lines().first { it.startsWith(prefix) }.substringAfter("--no-install-recommends").replace("--download-only", "").trim().split(' ').filter { it.isNotEmpty() }

    fun markInstalled(vararg pkgs: String) { status.parentFile.mkdirs(); status.appendText(pkgs.joinToString("") { "Package: $it\nStatus: install ok installed\n\n" }) }
    fun markRemoved(pkg: String) {
        if (!status.isFile) return
        status.writeText(status.readText().split("\n\n").filter { it.isNotBlank() && !it.startsWith("Package: $pkg\n") }.joinToString("") { it + "\n\n" })
    }

    override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
        val script = cmd.argv.last()
        fun out(vararg lines: String): CommandResult { lines.forEach(onLine); return CommandResult(0, lines.joinToString("\n"), false) }
        if ("/bin/su" in cmd.argv) {
            before("user:${script.substringAfter("androkern-look ").take(20)}")
            userCalls += script
            val lines = buildList {
                add("look.session=${if (sessionLive) "live" else "none"}")
                restart?.let { add("look.restart=$it") }; warn?.let { add("look.warn=$it") }
                add("look.result=ok")
            }
            return out(*lines.toTypedArray())
        }
        rootScripts += script
        when {
            "--download-only" in script -> {
                before("apt-download")
                aptFailure?.let { return CommandResult(100, it, false) }
                val pkgs = pkgsOf(script, "apt-get install")
                archives.mkdirs(); File(archives, "partial").mkdirs()
                val lines = mutableListOf("Reading package lists...", "Need to get 4,508 kB of archives.")
                for ((i, p) in pkgs.withIndex()) { lines += "Get:${i + 1} http://deb.debian.org/debian trixie/main arm64 $p all 1.0 [1,500 kB]"; File(archives, "${p}_1.0_all.deb").writeText("deb") }
                File(archives, "partial/junk.deb").writeText("half")
                lines += "Fetched 4,508 kB in 2s (2,254 kB/s)"
                return out(*lines.toTypedArray())
            }
            "apt-get -s install" in script -> { before("apt-simulate"); return out(*(listOf("Reading package lists...") + pkgsOf(script, "apt-get -s install").map { "Inst $it (1.0 Debian:13.1/stable [all])" } + listOf("Need to get 21.6 MB of archives.", "After this operation, 182 MB of additional disk space will be used.")).toTypedArray()) }
            script.contains("apt-get install -y --no-install-recommends") -> {
                before("apt-install")
                val pkgs = pkgsOf(script, "apt-get install")
                markInstalled(*pkgs.toTypedArray())
                return out(*pkgs.flatMap { listOf("Unpacking $it (1.0) ...", "Setting up $it (1.0) ...") }.toTypedArray())
            }
            "tar -xf" in script -> {
                before("unpack")
                val slug = Regex("unpack-([a-z0-9-]+)").find(script)!!.groupValues[1]
                val (dir, name) = when (slug) { "nordic" -> "usr/share/themes" to "Nordic"; else -> "usr/share/themes" to slug }
                File(layout.rootfs, "$dir/$name").mkdirs(); File(layout.rootfs, "$dir/$name/index.theme").writeText("[Desktop Entry]")
                File(layout.rootfs, "var/tmp/androkern-look").listFiles()?.forEach { if (it.isFile) it.delete() }
                return out("entry:$name")
            }
            "apt-mark auto" in script -> {
                before("release")
                val pk = Regex("for p in (.*?); do").find(script)!!.groupValues[1].split(' ')
                released += pk; pk.forEach { markRemoved(it) }
                return CommandResult(0, "", false)
            }
            script.contains("rm -rf '/usr/share/") -> { before("remove-files"); return CommandResult(0, "", false) }
        }
        before("other")
        return CommandResult(0, "", false)
    }
}

class FakeLookDownloader(val layout: Layout) : Downloader() {
    val calls = mutableListOf<String>()
    var failure: Throwable? = null
    var onProgress: ((Long, Long) -> Unit)? = null
    var before: (String) -> Unit = {}
    var cancelAfterPartial: (() -> Unit)? = null
    override fun download(url: String, dest: File, sha256: String, size: Long?, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
        calls += "$url|$sha256|$size"
        before("download")
        dest.parentFile!!.mkdirs()
        File(dest.path + ".part").writeText("partial")
        progress(100, size ?: 1000)
        cancelAfterPartial?.invoke()
        before("download-mid")
        if (cancelled()) throw dev.androkern.installer.net.DownloadCancelledException()
        failure?.let { throw it }
        progress(size ?: 1000, size ?: 1000)
        File(dest.path + ".part").delete(); dest.writeText("tarball")
        before("download-done")
    }
}

/** Everything a look test needs: layout, state, journal, fakes, the engine. */
class LookEnv(val layout: Layout, val catalog: Catalog = Catalog { File(catalogDir, it).readText() }, var free: Long = 40L shl 30, val protectedPkgs: Set<String> = setOf("fonts-inter", "xfce4")) {
    val store = StateStore(File(layout.state, "state.properties"))
    val journal = Journal(File(layout.state, "journal.log"))
    val guest = FakeLookGuest(layout)
    val downloader = FakeLookDownloader(layout)
    fun engine(): LookRunner = LookRunner(layout, store, journal, catalog.looks, "alice", File("/lib"), guest, protectedPackages = { protectedPkgs }, downloader = downloader, freeBytes = { free })
    val state get() = store.load()
    init {
        store.update { it.with("install.base", "done").with("addon.gui-xfce", "done") }
        File(layout.rootfs, "var/lib/androkern").mkdirs(); File(layout.rootfs, "var/lib/androkern/gui-xfce.manual-before").writeText("bash\n")
    }
    fun leftovers(): List<String> = buildList {
        File(layout.rootfs, "var/cache/apt/archives").walkTopDown().filter { it.isFile }.forEach { add(it.path) }
        File(layout.rootfs, "var/tmp/androkern-look").walkTopDown().filter { it.isFile }.forEach { add(it.path) }
        layout.downloads.listFiles { f -> f.name.startsWith("look-") }?.forEach { add(it.path) }
    }
    companion object {
        val catalogDir: File = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    }
}
