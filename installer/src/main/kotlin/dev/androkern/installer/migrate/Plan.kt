package dev.androkern.installer.migrate

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

enum class Kind(val code: Int) { DIR(1), FILE(2), SYMLINK(3) }

/** One entry of the stream. [path] is virtual: `home/...`, `rootfs/...`, `settings/app|addon/...`, `meta/...`. */
class PlanEntry(val path: String, val kind: Kind, val size: Long, val mode: Int, val mtime: Long, val link: String? = null, val file: File? = null, val bytes: ByteArray? = null)

/** What the sender can read. All of it is read-only: the sender never writes, renames or deletes. */
class Sources(
    val home: File, val rootfs: File,
    val appSettings: List<File> = emptyList(), val addonSettings: List<File> = emptyList(),
    /** Output of `dpkg --get-selections` style listing; produced by the app when asked for. */
    val packageList: () -> String = { "" },
)

class Plan(val entries: List<PlanEntry>, val selection: Selection) {
    val payloadBytes: Long = entries.sumOf { if (it.kind == Kind.FILE) it.size else 0L }
    val totalBytes: Long = ArchiveFormat.streamSize(entries)
    val fileCount: Int = entries.count { it.kind == Kind.FILE }
    val roots: Set<String> = entries.map { it.path.substringBefore('/') }.toSet()
    /** Identifies the listing; a resume with a changed listing restarts from zero instead of mixing two states. */
    val digest: String by lazy {
        val d = Crypto.newSha256()
        for (e in entries) d.update("${e.path}\u0000${e.kind.code}\u0000${e.size}\u0000${e.mtime}\u0000${e.link.orEmpty()}\n".toByteArray())
        Crypto.hex(d.digest())
    }
    fun summary() = PlanSummary(totalBytes, payloadBytes, fileCount, digest, selection.encode(), roots.sorted().joinToString(","))
}

data class PlanSummary(val totalBytes: Long, val payloadBytes: Long, val fileCount: Int, val digest: String, val selection: String, val roots: String)

object Planner {
    private const val EXEC = 0b001_001_001

    fun plan(src: Sources, sel: Selection): Plan {
        val out = ArrayList<PlanEntry>()
        val wantHome = Item.HOME in sel.items
        val wantDot = Item.DOTFILES in sel.items
        if (wantHome || wantDot || sel.sensitive.isNotEmpty()) planHome(src.home, sel, wantHome, wantDot, out)
        if (Item.SYSTEM_FULL in sel.items) walk(src.rootfs, "rootfs", out) { _, _ -> true }
        if (Item.PACKAGE_LIST in sel.items) {
            val b = src.packageList().toByteArray()
            out += PlanEntry("meta", Kind.DIR, 0, 0b111_101_101, 0)
            out += PlanEntry("meta/packages.list", Kind.FILE, b.size.toLong(), 0b110_100_100, 0, bytes = b)
        }
        if (Item.APP_SETTINGS in sel.items) planSettings("settings/app", src.appSettings, out)
        if (Item.ADDON_SETTINGS in sel.items) planSettings("settings/addon", src.addonSettings, out)
        // Parents first, then children, in a stable order: the stream is deterministic so resume by offset works.
        val sorted = out.distinctBy { it.path }.sortedBy { it.path }
        return Plan(sorted, sel)
    }

    /** `home/alice/.ssh/id` -> `.ssh/id`; empty for `home` and `home/alice`. */
    private fun userRel(virtual: String): String = virtual.substringAfter('/', "").substringAfter('/', "")

    private fun sensitiveOf(relUnderUser: String): Sensitive? = Sensitive.entries.firstOrNull { s -> s.paths.any { SafeRel.under(relUnderUser, it) } }

    private fun planHome(home: File, sel: Selection, wantHome: Boolean, wantDot: Boolean, out: MutableList<PlanEntry>) {
        val collected = ArrayList<PlanEntry>()
        walk(home, "home", collected) { rel, _ ->
            val under = userRel(rel)
            val sens = if (under.isEmpty()) null else sensitiveOf(under)
            when {
                sens != null -> sens in sel.sensitive
                under.isEmpty() -> true
                wantHome -> sel.homeExcludes.none { SafeRel.under(rel.removePrefix("home/"), it) }
                wantDot -> Dotfiles.isDotfile(under)
                else -> false
            }
        }
        if (wantHome) { out += collected; return }
        // Dotfiles and/or sensitive only: keep matching files and the directories that lead to them.
        val keepFiles = collected.filter { it.kind != Kind.DIR }
        val keep = HashSet<String>()
        for (e in keepFiles) { keep += e.path; var p = e.path; while (p.contains('/')) { p = p.substringBeforeLast('/'); keep += p } }
        out += collected.filter { it.kind == Kind.DIR && it.path in keep || it.kind != Kind.DIR }
        // A selected dotfile directory that is empty is still kept.
        out += collected.filter { it.kind == Kind.DIR && it.path !in keep && userRel(it.path).let { u -> u.isNotEmpty() && '/' !in u && (Dotfiles.isDotfile(u) && wantDot || sensitiveOf(u) in sel.sensitive) } }
    }

    private fun planSettings(prefix: String, files: List<File>, out: MutableList<PlanEntry>) {
        out += PlanEntry(prefix.substringBefore('/'), Kind.DIR, 0, 0b111_101_101, 0)
        out += PlanEntry(prefix, Kind.DIR, 0, 0b111_101_101, 0)
        for (f in files) if (f.exists()) walk(f, "$prefix/${f.name}", out) { _, _ -> true }
    }

    /** Walks [root] without following symlinks. Special files (sockets, fifos, devices) are skipped; hard links are read as plain files. */
    fun walk(root: File, virtual: String, out: MutableList<PlanEntry>, accept: (String, Boolean) -> Boolean) {
        if (!Files.exists(root.toPath(), LinkOption.NOFOLLOW_LINKS)) return
        fun visit(f: File, v: String, top: Boolean) {
            val p = f.toPath()
            val isLink = Files.isSymbolicLink(p)
            val isDir = !isLink && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
            val isFile = !isLink && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
            if (!top && !accept(v, isDir)) return
            if (!SafeRel.ok(v)) return // a name we could not extract safely (a backslash, a newline-free but odd name) is skipped
            val mode = (if (f.canExecute()) 0b111_101_101 else 0b110_100_100)
            when {
                isLink -> out += PlanEntry(v, Kind.SYMLINK, 0, mode, f.lastModified(), link = Files.readSymbolicLink(p).toString())
                isDir -> {
                    out += PlanEntry(v, Kind.DIR, 0, 0b111_101_101, f.lastModified())
                    f.listFiles()?.sortedBy { it.name }?.forEach { visit(it, "$v/${it.name}", false) }
                }
                isFile -> out += PlanEntry(v, Kind.FILE, f.length(), mode, f.lastModified(), file = f)
            }
        }
        visit(root, virtual, true)
    }
}

/** What the receiver needs and what the transfer will take. */
object Estimate {
    data class Space(val needed: Long, val free: Long) { val ok get() = free >= needed }

    /** The stream is kept as a file while it arrives and then extracted next to it: about twice the payload, plus slack. */
    fun spaceNeeded(totalBytes: Long, payloadBytes: Long): Long = totalBytes + payloadBytes + payloadBytes / 20 + 64L * 1024 * 1024
    fun check(summary: PlanSummary, free: Long) = Space(spaceNeeded(summary.totalBytes, summary.payloadBytes), free)

    /** Seconds for [bytes] at [bytesPerSecond] (a measured speed once known, otherwise [DEFAULT_BPS]). */
    fun seconds(bytes: Long, bytesPerSecond: Long = DEFAULT_BPS): Long = if (bytesPerSecond <= 0) -1 else (bytes + bytesPerSecond - 1) / bytesPerSecond
    const val DEFAULT_BPS = 20L * 1024 * 1024
}

/** What the sender offers, with sizes, for the "choose what to transfer" screen. */
class Inventory(val itemBytes: Map<Item, Long>, val homeFolders: List<Pair<String, Long>>, val sensitiveBytes: Map<Sensitive, Long>) {
    companion object {
        fun scan(src: Sources, compat: Compat.Ok): Inventory {
            fun size(sel: Selection) = Planner.plan(src, sel).payloadBytes
            val items = LinkedHashMap<Item, Long>()
            items[Item.HOME] = size(Selection(setOf(Item.HOME)))
            items[Item.DOTFILES] = size(Selection(setOf(Item.DOTFILES)))
            if (compat.rootfsAllowed) items[Item.SYSTEM_FULL] = size(Selection(setOf(Item.SYSTEM_FULL)))
            items[Item.PACKAGE_LIST] = 0
            items[Item.ADDON_SETTINGS] = size(Selection(setOf(Item.ADDON_SETTINGS)))
            items[Item.APP_SETTINGS] = size(Selection(setOf(Item.APP_SETTINGS)))
            val folders = ArrayList<Pair<String, Long>>()
            val users = src.home.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()
            for (u in users) u.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath()) }?.sortedBy { it.name }?.forEach { d ->
                val tmp = ArrayList<PlanEntry>(); Planner.walk(d, "x", tmp) { _, _ -> true }
                folders += "${u.name}/${d.name}" to tmp.sumOf { if (it.kind == Kind.FILE) it.size else 0L }
            }
            val sens = LinkedHashMap<Sensitive, Long>()
            for (s in Sensitive.entries) {
                val b = size(Selection(emptySet(), sensitive = setOf(s)))
                if (b > 0) sens[s] = b
            }
            return Inventory(items, folders, sens)
        }
    }
}
