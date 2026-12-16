package dev.androkern.installer.safety

import dev.androkern.installer.AppState
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.catalog.Addon
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Data directories as earlier app versions left them, generated from the project's history (git log of
 * `catalog/addons/gui-xfce.conf`, the state keys each runner writes, docs/migrations/HISTORY.md). A fixture is a function from
 * an empty [Layout] to a populated one, so the matrix can be run for every era without binary blobs in the repository.
 */
/** Scratch directories under the module's build directory: the shared /tmp is swept by other tools on build machines, which turned long suites flaky. */
private val scratch: File by lazy { File("build/tmp/safety-tests").absoluteFile.also { it.mkdirs() } }
fun tempRoot(): File = Files.createTempDirectory(scratch.toPath(), "t").toFile()

object Fixtures {
    val catalogDir: File = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    val catalog = Catalog { File(catalogDir, it).readText() }
    const val USER = "alice"

    /** The first add-on version that listed each package (from the history of the add-on definition). */
    val packageSince: Map<String, Int> = buildMap {
        for (p in listOf("dbus-x11", "fonts-dejavu-core", "fonts-noto-core", "libdrm2", "libegl1", "libexpat1", "libgl1", "libglx0", "libvulkan1",
            "libwayland-client0", "libwayland-egl1", "libx11-6", "libx11-xcb1", "libxcb-dri3-0", "libxcb-glx0", "libxcb-keysyms1", "libxcb-present0",
            "libxcb-randr0", "libxcb-shm0", "libxcb-sync1", "libxcb-xfixes0", "libxext6", "libxfixes3", "libxrandr2", "libxshmfence1", "libxxf86vm1",
            "libzstd1", "mesa-utils-bin", "pipewire", "pipewire-pulse", "vulkan-tools", "wireplumber", "xfce4", "xfce4-terminal", "xwayland")) put(p, 1)
        for (p in listOf("labwc", "libgtk-layer-shell0", "xkb-data")) put(p, 2)
        for (p in listOf("librsvg2-common", "tango-icon-theme", "wlr-randr")) put(p, 5)
        put("socat", 8)
        for (p in listOf("sassc", "libglib2.0-bin", "gsettings-desktop-schemas", "adwaita-icon-theme-legacy", "fonts-inter", "fonts-jetbrains-mono", "xfce4-whiskermenu-plugin")) put(p, 14)
    }

    /** Firefox was part of the add-on's package list from v6 to v12; since v13 it is the app "firefox" (catalog/apps), which an install without an app choice still stands for. */
    const val LEGACY_FIREFOX_SINCE = 6
    const val LEGACY_FIREFOX_UNTIL = 12

    /** Shipped file destinations by add-on version (v1 shipped no scripts; v13 is the current set, with the app launcher and env). */
    fun filesAt(version: Int, all: List<String>): List<String> {
        if (version >= 14) return all
        val all = all.filter { !it.endsWith("/androkern-look") }   // v14 added the Look Studio script
        val upTo12 = all.filter { !it.endsWith("/androkern-app") && !it.endsWith("/androkern-apps-env") }
        return when {
            version < 2 -> emptyList()
            version < 6 -> upTo12.filter { it.endsWith("androkern-session") || it.endsWith("androkern-gpu-env") }
            version < 8 -> upTo12.filter { it.endsWith("androkern-session") || it.endsWith("androkern-gpu-env") || it.endsWith("androkern-firefox-env") }
            version < 9 -> upTo12.filter { !it.endsWith("androkern-audio") && !it.endsWith("androkern-sink.conf") && !it.endsWith("androkern-wp-access.conf") }
            version < 10 -> upTo12.filter { !it.endsWith("androkern-wp-access.conf") }
            version < 13 -> upTo12
            else -> all
        }
    }

    class Fixture(val name: String, val schema: Int, val populate: (Layout) -> Unit) { override fun toString() = name }

    // --- building blocks -------------------------------------------------------------------------------------------

    /** The user's data: every kind of thing a home has (text, binary, deep nesting, empty dir, symlink, odd names, exec bit, dotfiles). */
    fun seedHome(layout: Layout, user: String = USER) {
        val h = File(layout.home, user).apply { mkdirs() }
        File(h, ".zshrc").writeText("export ZSH=\"\$HOME/.oh-my-zsh\"\nplugins=(git)\n")
        File(h, ".bash_history").writeText("ls\ncd projects\n")
        File(h, "notes").mkdirs(); File(h, "notes/todo.txt").writeText("buy milk\nwrite thesis\n")
        File(h, "projects/a/b/c/d/e").mkdirs(); File(h, "projects/a/b/c/d/e/deep.txt").writeText("deep")
        File(h, "bin").mkdirs(); File(h, "bin/run.sh").apply { writeText("#!/bin/sh\necho hi\n"); setExecutable(true) }
        File(h, "empty-dir").mkdirs()
        File(h, "data.bin").writeBytes(ByteArray(300_000) { (it * 7 + it / 13).toByte() })
        File(h, "café テスト.txt").writeText("unicode name")
        Files.createSymbolicLink(File(h, "link-to-notes").toPath(), java.nio.file.Paths.get("notes"))
        File(h, ".config/androkern").mkdirs(); File(h, ".config/androkern/gpu-off").writeText("")
    }

    fun seedRootfs(layout: Layout, version: String = "13.0") {
        File(layout.rootfs, "usr/bin").mkdirs(); File(layout.rootfs, "usr/bin/bash").writeText("#!elf")
        File(layout.rootfs, "etc").mkdirs(); File(layout.rootfs, "etc/os-release").writeText("PRETTY_NAME=\"Debian GNU/Linux 13\"\nID=debian\nVERSION_ID=\"13\"\n")
        File(layout.rootfs, "etc/resolv.conf").writeText("nameserver 1.1.1.1\n")
        File(layout.rootfs, "var/lib/dpkg").mkdirs(); File(layout.rootfs, "var/lib/dpkg/status").writeText("Package: bash\n")
        File(layout.rootfs, "etc/skel").mkdirs(); File(layout.rootfs, "etc/skel/.bashrc").writeText("# skel")
        File(layout.rootfs, "usr/local/share/fonts/meslo-lgs-nf").mkdirs()
        File(layout.rootfs, ".androkern-extracted").writeText("$version\n")
    }

    fun writeState(layout: Layout, schema: Int, vararg kv: Pair<String, String>) {
        layout.state.mkdirs()
        StateStore(layout).save(AppState(schema, kv.toMap()))
    }

    // --- eras --------------------------------------------------------------------------------------------------------

    /** Phase 1 app: schema 1, layers only, no downloads/ directory yet, no install. */
    val phase1 = Fixture("phase1-empty", 1) { l ->
        for (d in listOf(l.runtimeRoot, l.rootfs, l.home, l.state, l.tmp, l.backups)) d.mkdirs()
        writeState(l, 1, "created" to "1765000000000", "boot.attempts" to "0")
    }

    /** Phase 1 app that crashed once at startup (a second one still starts normally; the third enters safe mode). */
    val phase1CrashedOnce = Fixture("phase1-one-unhealthy-start", 1) { l -> phase1.populate(l); StateStore(l).update { it.with("boot.attempts", "1") } }

    /** A developer build from before the first migration existed: state file with no schema line semantics (schema 0 and keys). */
    val schema0WithKeys = Fixture("schema0-with-keys", 0) { l ->
        for (d in listOf(l.rootfs, l.home, l.state)) d.mkdirs()
        writeState(l, 0, "boot.attempts" to "0", "ui.theme" to "dark")
    }

    /** Phase 2 app: base system installed, no add-on. */
    fun baseInstalled(shell: String = "zsh") = Fixture("phase2-base-$shell", 1) { l ->
        phase1.populate(l); l.downloads.mkdirs(); seedRootfs(l); seedHome(l)
        StateStore(l).update { s ->
            var n = s
            for (st in listOf("preflight", "download", "extract", "configure", "packages", "account", "shell", "finalize")) if (st != "preflight") n = n.with("install.$st", "done")
            n.with("install.base", "done").with("install.shell", "set").with("account.user", USER).with("account.shell", shell).with("component.debian", "13.0")
        }
    }

    /** Phase 2 app killed while installing: unpacked rootfs without a marker, some stages recorded. */
    val installInterrupted = Fixture("phase2-install-interrupted-at-packages", 1) { l ->
        phase1.populate(l); l.downloads.mkdirs()
        File(l.rootfs, "usr/bin").mkdirs(); File(l.rootfs, "usr/bin/bash").writeText("#!elf"); File(l.rootfs, ".androkern-extracted").writeText("13.0\n")
        File(l.home, "$USER").mkdirs(); File(l.home, "$USER/kept.txt").writeText("user wrote this")
        StateStore(l).update { it.with("install.download", "done").with("install.extract", "done").with("install.configure", "done") }
        Journal(l.journalFile).apply { begin("install-base-1", "install debian 13.0"); step("install-base-1", "PACKAGES") }
    }

    /**
     * Add-on installed at [version]. [recordsPackages] mimics builds from after the add-on repair feature (they wrote the
     * package list); earlier builds did not, which makes the first repair unverified. Shipped files carry old content.
     */
    fun addonAt(version: Int, recordsPackages: Boolean, addon: Addon = catalog.guiXfce) = Fixture("addon-v$version${if (recordsPackages) "-with-package-record" else ""}", 1) { l ->
        baseInstalled().populate(l)
        val dests = filesAt(version, addon.files.map { it.dest })
        for (d in dests) File(l.rootfs, d.removePrefix("/")).also { it.parentFile.mkdirs() }.writeText("# fixture of add-on v$version\n$d\n")
        File(l.rootfs, "var/lib/androkern").mkdirs(); File(l.rootfs, "var/lib/androkern/${addon.id}.manual-before").writeText("bash\ncoreutils\n")
        // Builds before v13 had Firefox in the add-on's own list (v6 to v12); the record they wrote names it.
        val legacyFirefox = if (version in LEGACY_FIREFOX_SINCE..LEGACY_FIREFOX_UNTIL) listOf("firefox-esr") else emptyList()
        val pkgs = (addon.packages.distinct().filter { (packageSince[it] ?: 1) <= version } + legacyFirefox).sorted()
        StateStore(l).update { s ->
            var n = s.with("addon.${addon.id}", "done").with("component.${addon.id}", version.toString())
            if (recordsPackages) n = n.with("component.${addon.id}.packages", pkgs.joinToString(","))
            n.with("files.allFilesWanted", "false").with("desktop.scale", "1.5").with("future.unknown-key", "kept\nwith=odd\\chars")
        }
    }

    /** GPU component installed (state key + tree), the way GpuComponentRunner leaves it. */
    val gpuInstalled = Fixture("addon-v9+gpu-component", 1) { l ->
        addonAt(9, true).populate(l)
        val gpu = catalog.gpuMesa
        File(l.rootfs, gpu.extractRel).mkdirs(); File(l.rootfs, "${gpu.extractRel}/VERSION").writeText(gpu.version + "\n")
        StateStore(l).update { it.with("component.${gpu.id}", gpu.version) }
    }

    /** Add-on v13 with the app choice made: Chrome and VS Code, no Firefox (what "Settings > Desktop > Apps" leaves behind). */
    val appsChosen = Fixture("addon-v13+apps-chrome-vscode", 1) { l ->
        addonAt(13, true).populate(l)
        val core = catalog.guiXfce.packages.distinct()
        StateStore(l).update { it.with("addon.gui-xfce.apps", "chrome,vscode").with("component.gui-xfce.packages", (core + "google-chrome-stable" + "code").sorted().joinToString(",")) }
    }

    /** Add-on v14 with the Look Studio finished (Done): look keys and one installed option, as `LookRunner` leaves them (docs/migrations/HISTORY.md). */
    val looksDone = Fixture("addon-v14+look-done", 1) { l ->
        addonAt(14, true).populate(l)
        StateStore(l).update { it.with("look.done", "1").with("look.gtk", "orchis").with("look.icons", "papirus").with("look.accent", "#3DDC97").with("look.touch", "L")
            .with("look.installed", "gtk:orchis,icons:papirus").with("look.pkgs.gtk.orchis", "orchis-gtk-theme").with("look.pkgs.icons.papirus", "papirus-icon-theme") }
        File(l.rootfs, "opt/androkern/share/looks/gtk").mkdirs(); File(l.rootfs, "opt/androkern/share/looks/gtk/orchis.conf").writeText("# old copy of the option conf\nid=orchis\n")
    }

    /** Add-on v14 where the user skipped the Look Studio: only `look.skipped`. */
    val looksSkipped = Fixture("addon-v14+look-skipped", 1) { l ->
        addonAt(14, true).populate(l)
        StateStore(l).update { it.with("look.skipped", "1") }
    }

    /** All eras the matrix runs. */
    fun all(): List<Fixture> = buildList {
        add(phase1); add(phase1CrashedOnce); add(schema0WithKeys); add(baseInstalled("zsh")); add(baseInstalled("bash")); add(installInterrupted)
        for (v in 1..14) add(addonAt(v, recordsPackages = false))
        for (v in 6..14) add(addonAt(v, recordsPackages = true))
        add(gpuInstalled); add(appsChosen); add(looksDone); add(looksSkipped)
    }

    // --- measuring ---------------------------------------------------------------------------------------------------

    /** Content hash of a directory tree: names, types, bytes, symlink targets and the executable bit. Order independent of the filesystem. */
    fun treeHash(dir: File, skip: (String) -> Boolean = { false }): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun walk(f: File, rel: String) {
            if (rel.isNotEmpty() && skip(rel)) return
            val p = f.toPath()
            when {
                Files.isSymbolicLink(p) -> md.update("L:$rel->${Files.readSymbolicLink(p)}\n".toByteArray())
                f.isDirectory -> { md.update("D:$rel\n".toByteArray()); f.list()!!.sorted().forEach { walk(File(f, it), if (rel.isEmpty()) it else "$rel/$it") } }
                else -> { md.update("F:$rel:${if (f.canExecute()) "x" else "-"}:".toByteArray()); md.update(f.readBytes()); md.update("\n".toByteArray()) }
            }
        }
        if (dir.exists()) walk(dir, "")
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun homeHash(l: Layout) = treeHash(l.home)

    /** Sorted relative paths of everything under [dir] (files, directories and links), for comparing the shape of two trees. */
    fun listing(dir: File, skip: (String) -> Boolean = { false }): List<String> {
        val out = ArrayList<String>()
        fun walk(f: File, rel: String) {
            for (n in f.list().orEmpty().sorted()) {
                val r = if (rel.isEmpty()) n else "$rel/$n"; if (skip(r)) continue
                out += r
                val c = File(f, n); if (!Files.isSymbolicLink(c.toPath()) && c.isDirectory) walk(c, r)
            }
        }
        walk(dir, ""); return out
    }

    /** Copies a whole data directory, links included, exactly as a process death freezes it. */
    fun snapshot(from: File, to: File) {
        fun copy(src: File, dst: File) {
            val p = src.toPath()
            when {
                Files.isSymbolicLink(p) -> Files.createSymbolicLink(dst.toPath(), Files.readSymbolicLink(p))
                src.isDirectory -> { dst.mkdirs(); src.listFiles()!!.forEach { copy(it, File(dst, it.name)) } }
                else -> Files.copy(p, dst.toPath(), StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS)
            }
        }
        copy(from, to)
    }

    fun snapshotOf(layout: Layout): Layout = Layout(tempRoot().resolve("data").also { snapshot(layout.root, it) })

    /** State keys except the ones the startup itself changes (crash counter, timestamps). */
    fun stableState(l: Layout): Map<String, String> = StateStore(l).load().values.filterKeys { !it.startsWith("boot.") && it != "created" }
}
