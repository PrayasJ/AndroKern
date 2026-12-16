package dev.androkern.installer.look

import dev.androkern.installer.AppState
import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.InsufficientSpaceException
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import dev.androkern.installer.catalog.AccentMode
import dev.androkern.installer.catalog.LookCatalog
import dev.androkern.installer.catalog.LookIds
import dev.androkern.installer.catalog.LookOption
import dev.androkern.installer.catalog.OptionRef
import dev.androkern.installer.exec.CommandResult
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.GuestScripts
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.guest.ProotConfig
import dev.androkern.installer.net.ChecksumMismatchException
import dev.androkern.installer.net.DiskFullException
import dev.androkern.installer.net.DownloadCancelledException
import dev.androkern.installer.net.DownloadException
import dev.androkern.installer.net.Downloader
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Internal: carries a classified error out of the install pipeline. */
class LookFailure(val error: LookError, cause: Throwable? = null) : Exception(error.message, cause)

/**
 * The Look Studio engine (docs/LOOK-STUDIO-SPEC.md). Installs only the packages and pinned downloads of the option the user picks, applies the
 * selection to the running session through `androkern-look`, keeps the committed state, and removes every leftover of fetching.
 *
 * State keys (all additive, no schema bump): `look.<area>`, `look.accent`, `look.touch`, `look.font.size|mono.size|cursor.size`, `look.chrome.<key>`,
 * `look.done`, `look.skipped`, `look.installed` (`area:id` list), `look.pkgs.<area>.<id>`, `look.files.<area>.<id>`, `look.preview` (installed since the
 * last commit), `look.wanted` (an interrupted or retryable install, its partial download is kept), `look.data`.
 */
class LookRunner(
    private val layout: Layout,
    private val store: StateStore,
    private val journal: Journal,
    override val catalog: LookCatalog,
    private val user: String,
    private val nativeLibDir: File,
    private val runner: CommandRunner,
    /** Packages of the add-on and the chosen apps: never released by a removal here. */
    private val protectedPackages: () -> Set<String> = { emptySet() },
    private val downloader: Downloader = Downloader(),
    private val freeBytes: () -> Long = { layout.root.usableSpace },
    private val clock: () -> Long = System::currentTimeMillis,
    private val snapshot: String = "/var/lib/androkern/gui-xfce.manual-before",
) : LookEngine {
    companion object {
        const val GUEST_SCRIPT = "/opt/androkern/bin/androkern-look"
        const val MARGIN_MB = 150L
        private const val MB = 1024L * 1024L
        private val AREAS_WITH_STATE = listOf("appearance", "gtk", "icons", "cursor", "font", "mono", "panel", "chrome", "wallpaper", "terminal", "desktop")
    }

    private val proot get() = ProotConfig(nativeLibDir, layout)
    private val lock = Any()
    @Volatile private var cancelled = false
    private var systemDark = true
    private var working: LookSelection = loadCommitted()
    private var lastChrome: String? = null
    private var previewActive = false
    /** Packages (with dependencies) the last simulation said an option would install: the item count of the download progress. */
    private val quotedPackages = HashMap<OptionRef, List<String>>()
    private val archives get() = File(layout.rootfs, "var/cache/apt/archives")
    private val staging get() = File(layout.rootfs, LookScripts.STAGING.removePrefix("/"))

    // --- state -------------------------------------------------------------------------------------------------------------

    private fun loadCommitted(): LookSelection {
        val s = store.load()
        return LookSelection(
            options = catalog.areas.mapNotNull { a -> s.get("look.${a.id}")?.takeIf { catalog.option(a.id, it) != null }?.let { a.id to it } }.toMap(),
            accent = s.get("look.accent")?.takeIf { LookIds.HEX.matches(it) },
            touch = s.get("look.touch")?.takeIf { it in setOf("S", "M", "L") } ?: "M",
            fontSize = s.get("look.font.size")?.toIntOrNull(), monoSize = s.get("look.mono.size")?.toIntOrNull(), cursorSize = s.get("look.cursor.size")?.toIntOrNull(),
            chrome = s.values.filterKeys { it.startsWith("look.chrome.") }.mapKeys { it.key.removePrefix("look.chrome.") }.filter { LookChrome.validOverride(it.key, it.value) },
        )
    }

    private fun refs(key: String): Set<OptionRef> = store.load().get(key).orEmpty().split(',').filter { it.isNotEmpty() }.mapNotNull { runCatching { OptionRef.parse(it) }.getOrNull() }.toSet()
    private fun refValue(r: Set<OptionRef>): String? = r.map { it.toString() }.sorted().joinToString(",").ifEmpty { null }
    private fun installedRefs() = refs("look.installed")

    private fun persist(sel: LookSelection) {
        store.update { s ->
            var n: AppState = s
            for (a in AREAS_WITH_STATE) n = n.with("look.$a", sel.options[a])
            n = n.with("look.accent", sel.accent).with("look.touch", sel.touch)
                .with("look.font.size", sel.fontSize?.toString()).with("look.mono.size", sel.monoSize?.toString()).with("look.cursor.size", sel.cursorSize?.toString())
            for (k in n.values.keys.filter { it.startsWith("look.chrome.") }) n = n.with(k, null)
            for ((k, v) in sel.chrome) n = n.with("look.chrome.$k", v)
            n
        }
    }

    override fun committed(): LookSelection = loadCommitted()
    override fun selection(): LookSelection = working

    override fun status(): LookStatus {
        val s = store.load()
        return when {
            previewActive || working != loadCommitted() -> LookStatus.Configuring(preview = true)
            s.get("look.done") == "1" -> LookStatus.Done
            s.get("look.skipped") == "1" -> LookStatus.Skipped
            else -> LookStatus.NotConfigured
        }
    }

    override fun setSystemDark(dark: Boolean, listener: LookListener): SelectResult = op {
        val changed = dark != systemDark
        systemDark = dark
        if (!changed || working.choice(catalog, "appearance") != "auto") return@op SelectResult(true, AppliedState.APPLIED_LIVE)
        previewActive = true
        val r = applyToGuest(working, preview = true)
        chromeFor(listener, r)
    }
    override fun sessionEnv(): Map<String, String> =
        if (loadCommitted().choice(catalog, "appearance") == "auto") mapOf("ANDROKERN_SCHEME" to if (systemDark) "dark" else "light") else emptyMap()

    // --- views and plans -----------------------------------------------------------------------------------------------------

    private fun isInstalled(o: LookOption): Boolean {
        if (o.builtin || !o.needsInstall) return true
        val check = o.recipe["check"]
        if (check != null && File(layout.rootfs, check.removePrefix("/")).exists()) return true
        return o.ref in installedRefs()
    }

    private fun installState(o: LookOption) = when { o.builtin || !o.needsInstall -> InstallState.BUILTIN; isInstalled(o) -> InstallState.INSTALLED; else -> InstallState.NOT_INSTALLED }

    private fun conflictReason(sel: LookSelection, o: LookOption): String? {
        for (a in catalog.areas) {
            val other = catalog.option(a.id, sel.choice(catalog, a.id)) ?: continue
            if (other.ref == o.ref || other.area == o.area) continue
            if (o.conflicts.contains(other.ref) || other.conflicts.contains(o.ref)) return "${o.title} cannot be used together with ${other.title}."
        }
        return null
    }

    override fun areas(): List<AreaView> {
        val comm = loadCommitted(); val previewed = refs("look.preview")
        val gtkForced = catalog.option("gtk", working.choice(catalog, "gtk"))?.let { g -> g.forcesAppearance?.let { g to it } }
        return catalog.areas.map { a ->
            val sel = working.choice(catalog, a.id)
            val views = a.options.map { o ->
                var blocked = conflictReason(working, o)
                if (blocked == null && a.id == "appearance" && gtkForced != null && o.id != gtkForced.second)
                    blocked = "${gtkForced.first.title} only has a ${gtkForced.second} variant."
                OptionView(o, installState(o), selected = o.id == sel, committed = o.id == comm.choice(catalog, a.id), blocked = blocked,
                    previewedOnly = o.ref in previewed && o.ref !in committedRefs(comm))
            }
            AreaView(a, views, sel, comm.choice(catalog, a.id), locked = if (a.id == "appearance" && gtkForced != null) "${gtkForced.first.title} only has a ${gtkForced.second} variant." else null)
        }
    }

    private fun committedRefs(sel: LookSelection): Set<OptionRef> = catalog.areas.map { OptionRef(it.id, sel.choice(catalog, it.id)) }.toSet()

    override fun chromeThemeText(): String = LookChrome.text(catalog, working, systemDark)

    override fun plan(area: String, option: String): Plan {
        val o = catalog.option(area, option) ?: return Plan(working, emptyList(), 0, 0, emptyList(), "That option is not available in this version of the app.")
        var sel = working.with(area, option)
        val side = mutableListOf<String>()
        val queue = ArrayDeque(listOf(o)); val seen = mutableSetOf(o.ref)
        val all = mutableListOf(o)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (r in cur.requires) {
                val t = catalog.option(r) ?: continue
                if (r.area == o.area && r != o.ref) return Plan(working, emptyList(), 0, 0, emptyList(), "${cur.title} needs ${t.title}, which is in the same group.")
                if (sel.choice(catalog, r.area) != r.id) { sel = sel.with(r.area, r.id); side += "${cur.title} also selects ${t.title}." }
                if (seen.add(r)) { queue += t; all += t }
            }
        }
        for (x in all) conflictReason(sel, x)?.let { return Plan(working, emptyList(), 0, 0, emptyList(), it) }
        // a theme with one variant decides light or dark
        val forced = all.firstNotNullOfOrNull { it.forcesAppearance }
        if (area == "appearance") {
            val g = catalog.option("gtk", sel.choice(catalog, "gtk"))
            val f = g?.forcesAppearance
            if (f != null && option != f) return Plan(working, emptyList(), 0, 0, emptyList(), "${g.title} only has a $f variant. Pick another widget theme first.")
        }
        if (forced != null && sel.choice(catalog, "appearance") != forced) {
            sel = sel.with("appearance", forced)
            side += "${o.title} only has a $forced variant, so Appearance switches to $forced."
        }
        val need = all.filter { !isInstalled(it) }
        return Plan(sel, need, need.sumOf { it.downloadMb }, need.sumOf { it.diskMb }, side, null)
    }

    override fun quote(area: String, option: String, simulate: Boolean): SizeQuote {
        val o = catalog.option(area, option) ?: return SizeQuote(0, 0, true, emptyList(), true)
        if (isInstalled(o)) return SizeQuote(0, 0, true, o.packages, true)
        val dlFiles = o.downloads.sumOf { it.size }
        var dl = o.downloadMb * MB + dlFiles; var inst = o.diskMb * MB; var exact = false
        if (simulate && o.packages.isNotEmpty()) {
            val missing = o.packages.filter { !dpkgInstalled(it) }
            if (missing.isEmpty()) return SizeQuote(0, 0, true, o.packages, true)
            var need: Long? = null; var disk: Long? = null; val inst0 = mutableListOf<String>()
            val r = guestRoot(LookScripts.simulate(missing), 180) { l -> when (val e = AptOutput.parse(l)) { is AptEvent.Need -> need = e.bytes; is AptEvent.Disk -> disk = e.bytes; is AptEvent.Inst -> inst0 += e.pkg; else -> {} } }
            if (r.ok && need != null && disk != null) {
                dl = need!! + dlFiles; inst = if (o.downloads.isEmpty()) disk!! else maxOf(disk!!, o.diskMb * MB); exact = o.downloads.isEmpty()
                if (inst0.isNotEmpty()) { quotedPackages[o.ref] = inst0.toList(); return SizeQuote(dl, inst, exact, inst0.toList(), false) }
            }
        }
        return SizeQuote(dl, inst, exact, o.packages, false)
    }

    // --- guest access ----------------------------------------------------------------------------------------------------------

    private fun guestRoot(script: String, timeoutSec: Long = 3600, onLine: (String) -> Unit = {}): CommandResult =
        runner.run(Proot.asRoot(proot, listOf("/bin/bash", "-c", script)), null, timeoutSec, onLine)

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun guestUser(args: String, timeoutSec: Long = 300): CommandResult =
        runner.run(Proot.asUser(proot, user, "$GUEST_SCRIPT $args"), null, timeoutSec)

    /** `dpkg` status file on the host: is the package fully installed? Cheap; no guest process. */
    private fun dpkgInstalled(pkg: String): Boolean {
        val f = File(layout.rootfs, "var/lib/dpkg/status").takeIf { it.isFile } ?: return false
        var inBlock = false
        f.useLines { lines ->
            for (l in lines) {
                if (l.startsWith("Package: ")) inBlock = l.removePrefix("Package: ").trim() == pkg
                else if (inBlock && l.startsWith("Status: ")) return l.endsWith(" installed") && !l.contains("not-installed")
            }
        }
        return false
    }

    /** Arguments of `androkern-look apply` for [sel]; accent is left out when the user has none (each theme has its own default). */
    internal fun applyArgs(sel: LookSelection): List<String> = buildList {
        add("appearance=${sel.choice(catalog, "appearance")}")
        add("scheme=${LookChrome.scheme(catalog, sel, systemDark)}")
        for (a in listOf("gtk", "icons", "cursor", "font", "mono", "panel", "wallpaper", "terminal")) add("$a=${sel.choice(catalog, a)}")
        add("touch=${sel.touch}")
        add("decoration=${LookChrome.buttonSide(catalog, sel)}")
        LookChrome.resolveAccent(catalog, sel, LookChrome.scheme(catalog, sel, systemDark))?.let { add("accent=$it") }
        sel.fontSize?.let { add("font.size=$it") }; sel.monoSize?.let { add("mono.size=$it") }; sel.cursorSize?.let { add("cursor.size=$it") }
    }

    private fun applyToGuest(sel: LookSelection, preview: Boolean): SelectResult {
        val args = applyArgs(sel).joinToString(" ") { q(it) }
        val r = guestUser("apply --live ${if (preview) "--preview " else ""}$args")
        if (r.exitCode == 127 || "No such file" in r.output && GUEST_SCRIPT in r.output)
            return SelectResult(false, AppliedState.FAILED, message = "The desktop needs a repair before looks can be applied.", error = LookError(LookErrorKind.GUEST, "androkern-look is missing in the desktop. Repair the desktop in Settings.", false))
        if (!r.ok) return SelectResult(false, AppliedState.FAILED, message = "Applying the look failed.", error = LookError(LookErrorKind.GUEST, "androkern-look exited with ${r.exitCode}: ${r.output.takeLast(200)}", true))
        val lines = r.output.lines()
        val warnings = lines.filter { it.startsWith("look.warn=") }.map { it.removePrefix("look.warn=") }
        val restart = lines.firstOrNull { it.startsWith("look.restart=") }?.removePrefix("look.restart=")?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        val live = lines.any { it == "look.session=live" }
        val state = when { !live -> AppliedState.NO_SESSION; restart.isNotEmpty() -> AppliedState.SAVED_RESTART_NEEDED; else -> AppliedState.APPLIED_LIVE }
        return SelectResult(true, state, restart, warnings.firstOrNull(), null, false, warnings)
    }

    // --- data ----------------------------------------------------------------------------------------------------------------------

    override fun syncData(): Boolean = synchronized(lock) {
        var wrote = false
        for ((dest, content) in catalog.dataFiles()) {
            val target = File(layout.rootfs, dest.removePrefix("/"))
            if (target.isFile && target.length() == content.toByteArray().size.toLong() && target.readText() == content) continue
            target.parentFile!!.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            tmp.writeText(content); tmp.setReadable(true, false); tmp.setWritable(true, true)
            if (!tmp.renameTo(target)) { tmp.delete(); throw IOException("could not write $dest") }
            wrote = true
        }
        if (wrote) store.update { it.with("look.data", clock().toString()) }
        wrote
    }

    // --- changing the selection ---------------------------------------------------------------------------------------------------

    override fun cancel() { cancelled = true }

    private fun <T> op(f: () -> T): T = synchronized(lock) { cancelled = false; f() }

    private fun chromeFor(listener: LookListener, result: SelectResult): SelectResult {
        val t = chromeThemeText()
        val changed = t != lastChrome
        lastChrome = t
        listener.chrome(t)
        return result.copy(chromeChanged = changed)
    }

    private fun failed(e: Throwable): SelectResult {
        val err = toError(e)
        return SelectResult(false, AppliedState.FAILED, message = err.message, error = err)
    }

    internal fun toError(e: Throwable): LookError = when (e) {
        is LookFailure -> e.error
        is InsufficientSpaceException -> LookError(LookErrorKind.NO_SPACE, "Not enough free storage: about ${e.neededMb} MB needed, ${e.availableMb} MB free.", retryable = true)
        is DownloadCancelledException -> LookError(LookErrorKind.CANCELLED, "Cancelled.", retryable = true)
        is ChecksumMismatchException -> LookError(LookErrorKind.CHECKSUM, "The downloaded file did not match its checksum and was discarded. Try again; if it keeps failing the source may have changed.", retryable = true)
        is DiskFullException -> LookError(LookErrorKind.NO_SPACE, e.message ?: "Not enough free storage.", retryable = true)
        is DownloadException -> LookError(if (e.retryable) LookErrorKind.NO_NETWORK else LookErrorKind.OTHER, if (e.retryable) "The download did not finish. Check the connection and try again; it continues where it stopped." else (e.message ?: "Download failed."), e.retryable)
        is LookCancelled -> LookError(LookErrorKind.CANCELLED, "Cancelled.", retryable = true)
        else -> LookError(LookErrorKind.OTHER, e.message ?: e.javaClass.simpleName, retryable = false)
    }

    private class LookCancelled : Exception("cancelled")
    private fun checkCancel() { if (cancelled) throw LookCancelled() }

    override fun select(area: String, option: String, listener: LookListener): SelectResult = op {
        val p = plan(area, option)
        if (p.refused != null) return@op SelectResult(false, AppliedState.FAILED, message = p.refused, error = LookError(LookErrorKind.REFUSED, p.refused, false))
        val before = working
        try {
            if (p.toInstall.isNotEmpty()) ensureInstalled(p.toInstall, listener)
            syncData()
            working = p.result; previewActive = true
            listener.progress(LookProgress(OptionRef(area, option), LookStage.APPLYING, "Applying ${catalog.option(area, option)!!.title}"))
            val r = applyToGuest(working, preview = true)
            if (!r.ok) { working = before; applyToGuest(before, preview = true); return@op chromeFor(listener, r) }
            listener.progress(LookProgress(OptionRef(area, option), LookStage.DONE, "Applied"))
            chromeFor(listener, r.copy(message = r.message ?: p.sideEffects.firstOrNull()))
        } catch (e: Throwable) {
            working = before
            chromeFor(listener, failed(e))
        }
    }

    private fun change(listener: LookListener, edit: (LookSelection) -> LookSelection, guest: Boolean = true): SelectResult = op {
        val before = working
        working = edit(before); previewActive = true
        if (working == before) return@op chromeFor(listener, SelectResult(true, AppliedState.APPLIED_LIVE))
        val r = if (guest) { syncData(); applyToGuest(working, preview = true) } else SelectResult(true, AppliedState.APPLIED_LIVE)
        if (!r.ok) { working = before; return@op chromeFor(listener, r) }
        chromeFor(listener, r)
    }

    override fun setAppearance(value: String, listener: LookListener): SelectResult = select("appearance", value, listener)
    override fun setAccent(hex: String?, listener: LookListener): SelectResult {
        if (hex != null && !LookIds.HEX.matches(hex)) return SelectResult(false, AppliedState.FAILED, message = "Use a colour like #3DDC97.", error = LookError(LookErrorKind.REFUSED, "bad colour", false))
        val g = catalog.option("gtk", working.choice(catalog, "gtk"))
        if (hex != null && g?.accentMode == AccentMode.FIXED) return SelectResult(false, AppliedState.FAILED, message = "${g.title} has a fixed accent colour.", error = LookError(LookErrorKind.REFUSED, "fixed accent", false))
        return change(listener, { it.copy(accent = hex?.uppercase()) })
    }
    override fun setTouch(size: String, listener: LookListener): SelectResult {
        if (size !in setOf("S", "M", "L")) return SelectResult(false, AppliedState.FAILED, message = "Size must be S, M or L.", error = LookError(LookErrorKind.REFUSED, "bad size", false))
        return change(listener, { it.copy(touch = size) })
    }
    override fun setSize(kind: SizeKind, value: Int?, listener: LookListener): SelectResult {
        if (value != null && value !in 6..40) return SelectResult(false, AppliedState.FAILED, message = "Size must be between 6 and 40.", error = LookError(LookErrorKind.REFUSED, "bad size", false))
        return change(listener, { when (kind) { SizeKind.FONT -> it.copy(fontSize = value); SizeKind.MONO -> it.copy(monoSize = value); SizeKind.CURSOR -> it.copy(cursorSize = value) } })
    }
    override fun setChrome(key: String, value: String?, listener: LookListener): SelectResult {
        if (value != null && !LookChrome.validOverride(key, value)) return SelectResult(false, AppliedState.FAILED, message = "That title bar setting is not valid.", error = LookError(LookErrorKind.REFUSED, "bad chrome value", false))
        if (key !in LookChrome.OVERRIDABLE) return SelectResult(false, AppliedState.FAILED, message = "Unknown title bar setting.", error = LookError(LookErrorKind.REFUSED, "unknown key", false))
        return change(listener, { it.copy(chrome = if (value == null) it.chrome - key else it.chrome + (key to value)) }, guest = key == "button.side")
    }

    override fun resetToDefault(listener: LookListener): SelectResult = change(listener, { LookSelection() })

    // --- install pipeline ----------------------------------------------------------------------------------------------------------

    private fun progress(l: LookListener, o: OptionRef?, stage: LookStage, detail: String, done: Long = 0, total: Long = 0, started: Long = clock(), idx: Int = 0, n: Int = 0, pk: List<String> = emptyList()) {
        val secs = (clock() - started) / 1000.0
        l.progress(LookProgress(o, stage, detail, done, total, if (secs > 0.5 && done > 0) (done / secs).toLong() else 0, idx, n, pk))
    }

    private fun ensureInstalled(options: List<LookOption>, listener: LookListener) {
        val opId = "look-select-${options.first().area}-${options.first().id}-${clock()}"
        journal.begin(opId, "look install ${options.joinToString(" ") { it.ref.toString() }}")
        store.update { it.with("look.wanted", refValue(options.map { o -> o.ref }.toSet())) }
        var keepPartial = false
        val archivesBefore = archives.list()?.toSet().orEmpty()
        try {
            journal.step(opId, "PREFLIGHT")
            progress(listener, options.first().ref, LookStage.RESOLVING, "Working out what to fetch")
            checkCancel()
            var needBytes = 0L
            for (o in options) { val qt = quote(o.area, o.id, simulate = true); needBytes += qt.downloadBytes + qt.installBytes }
            val needMb = needBytes / MB + MARGIN_MB; val haveMb = freeBytes() / MB
            if (haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)
            for (o in options) {
                checkCancel()
                if (o.packages.isNotEmpty()) installPackages(opId, o, listener)
                if (o.downloads.isNotEmpty()) installDownloads(opId, o, listener)
                recordInstalled(o)
            }
            journal.step(opId, "CLEANUP")
            progress(listener, options.first().ref, LookStage.CLEANING, "Cleaning up")
            cleanupAfterInstall(archivesBefore, keepPartialFor = emptySet())
            store.update { it.with("look.wanted", null) }
            journal.commit(opId)
        } catch (e: Throwable) {
            val err = toError(e)
            keepPartial = err.retryable && err.kind != LookErrorKind.CANCELLED && err.kind != LookErrorKind.CHECKSUM
            // everything that was only needed to fetch goes; a partial download stays only while a retry is still wanted
            runCatching { cleanupAfterInstall(archivesBefore, keepPartialFor = if (keepPartial) options.flatMap { it.downloads }.map { partialName(it.fileName, it.url) }.toSet() else emptySet()) }
            if (!keepPartial) runCatching { store.update { it.with("look.wanted", null) } }
            journal.abort(opId, err.message)
            throw e
        }
    }

    private fun recordInstalled(o: LookOption) {
        store.update { s ->
            val inst = (refs("look.installed") + o.ref); val prev = refs("look.preview")
            val wasInstalledBefore = o.ref in refs("look.installed")
            var n = s.with("look.installed", refValue(inst))
            if (!wasInstalledBefore) n = n.with("look.preview", refValue(prev + o.ref))
            if (o.packages.isNotEmpty()) n = n.with("look.pkgs.${o.area}.${o.id}", o.packages.sorted().joinToString(","))
            n
        }
    }

    private fun installPackages(opId: String, o: LookOption, listener: LookListener) {
        val missing = o.packages.filter { !dpkgInstalled(it) }
        if (missing.isEmpty()) return
        journal.step(opId, "DOWNLOAD ${o.ref}")
        val started = clock()
        var done = 0L; var total = 0L; var idx = 0
        val ref = o.ref
        val count = quotedPackages[ref]?.size ?: 0
        progress(listener, ref, LookStage.RESOLVING, "Refreshing package lists", started = started)
        // snapshot of the manual packages: removal needs it to put the marks back (same file the add-on runner keeps)
        guestRoot("set -eu\nmkdir -p /var/lib/androkern\n[ -f $snapshot ] || apt-mark showmanual | sort > $snapshot\n", 120)
        val dl = guestRoot(LookScripts.download(missing)) { line ->
            listener.line(line)
            when (val e = AptOutput.parse(line)) {
                is AptEvent.Need -> total = e.bytes
                is AptEvent.Fetch -> { idx++; done += e.bytes; progress(listener, ref, LookStage.DOWNLOADING, "Downloading ${e.pkg}", done, total, started, idx, count, listOf(e.pkg)) }
                is AptEvent.Fetched -> { done = e.bytes; progress(listener, ref, LookStage.DOWNLOADING, "Downloaded", done, maxOf(total, done), started, idx, count) }
                else -> {}
            }
        }
        if (!dl.ok) throw LookFailure(AptOutput.classify(dl.output))
        checkCancel()
        journal.step(opId, "INSTALL ${o.ref}")
        var installing = 0
        val ins = guestRoot(LookScripts.install(missing)) { line ->
            listener.line(line)
            when (val e = AptOutput.parse(line)) {
                is AptEvent.Unpack -> { installing++; progress(listener, ref, LookStage.UNPACKING, "Unpacking ${e.pkg}", 0, 0, started, installing, count, listOf(e.pkg)) }
                is AptEvent.Setup -> progress(listener, ref, LookStage.INSTALLING, "Installing ${e.pkg}", 0, 0, started, installing, count, listOf(e.pkg))
                else -> {}
            }
        }
        if (!ins.ok) throw LookFailure(AptOutput.classify(ins.output))
    }

    private fun partialName(fileName: String, url: String) = "look-${url.hashCode().toUInt().toString(16)}-$fileName"

    private fun installDownloads(opId: String, o: LookOption, listener: LookListener) {
        for ((i, d) in o.downloads.withIndex()) {
            val check = o.recipe["check"]
            if (check != null && File(layout.rootfs, check.removePrefix("/")).exists()) continue
            checkCancel()
            journal.step(opId, "FETCH ${o.ref}")
            val started = clock()
            val file = File(layout.downloads, partialName(d.fileName, d.url))
            downloader.download(d.url, file, d.sha256, d.size, progress = { done, total ->
                progress(listener, o.ref, if (total > 0 && done >= total) LookStage.VERIFYING else LookStage.DOWNLOADING, if (total > 0 && done >= total) "Verifying ${d.fileName}" else "Downloading ${d.fileName}", done, total, started, i + 1, o.downloads.size)
            }, cancelled = { cancelled })
            checkCancel()
            journal.step(opId, "UNPACK ${o.ref}")
            progress(listener, o.ref, LookStage.UNPACKING, "Unpacking ${d.fileName}", started = started, idx = i + 1, n = o.downloads.size)
            staging.mkdirs()
            val staged = File(staging, d.fileName)
            Files.copy(file.toPath(), staged.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            val entries = mutableListOf<String>()
            val r = guestRoot(LookScripts.unpack(d.fileName, d.guestDir, o.id), 900) { l -> if (l.startsWith("entry:")) entries += l.removePrefix("entry:") }
            if (!r.ok) throw LookFailure(LookError(LookErrorKind.GUEST, "Unpacking ${d.fileName} failed: ${r.output.takeLast(200)}", retryable = true))
            val chk = o.recipe["check"]
            if (chk != null && !File(layout.rootfs, chk.removePrefix("/")).exists()) throw LookFailure(LookError(LookErrorKind.GUEST, "The downloaded ${o.title} is not usable (no $chk).", retryable = false))
            store.update { it.with("look.files.${o.area}.${o.id}", entries.sorted().joinToString(",")) }
            file.delete()
        }
    }

    // --- cleanup ------------------------------------------------------------------------------------------------------------------------

    /**
     * Deletes what fetching left: apt archives we added (host side, so it works without a guest process), staging trees, finished tarballs of looks
     * and, unless a retry is wanted, partial downloads. Never touches home/ or anything of the user's.
     */
    private fun cleanupAfterInstall(archivesBefore: Set<String>?, keepPartialFor: Set<String>) {
        archives.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".deb") && (archivesBefore == null || f.name !in archivesBefore)) f.delete()
        }
        File(archives, "partial").listFiles()?.forEach { if (it.isFile) it.delete() }
        deleteTree(staging)
        layout.downloads.listFiles { f -> f.name.startsWith("look-") }?.forEach { f ->
            val keep = f.name.removeSuffix(".part") in keepPartialFor && f.name.endsWith(".part")
            if (!keep) f.delete()
        }
    }

    private fun leftovers(keepWanted: Boolean): List<File> {
        val out = mutableListOf<File>()
        archives.listFiles()?.filterTo(out) { it.isFile && it.name.endsWith(".deb") }
        File(archives, "partial").listFiles()?.filterTo(out) { it.isFile }
        if (staging.exists()) out += staging
        layout.downloads.listFiles { f -> f.name.startsWith("look-") }?.let { fs ->
            val wanted = keepWanted && store.load().get("look.wanted") != null
            out += fs.filter { !(wanted && it.name.endsWith(".part")) }
        }
        return out
    }

    private fun sizeOf(f: File): Long = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()

    override fun leftoverBytes(): Long = leftovers(keepWanted = true).sumOf { sizeOf(it) }

    override fun cleanLeftovers(): Long = synchronized(lock) {
        val files = leftovers(keepWanted = true); val bytes = files.sumOf { sizeOf(it) }
        cleanupAfterInstall(null, keepPartialFor = if (store.load().get("look.wanted") != null) layout.downloads.listFiles { f -> f.name.startsWith("look-") && f.name.endsWith(".part") }?.map { it.name.removeSuffix(".part") }?.toSet().orEmpty() else emptySet())
        bytes
    }

    private fun deleteTree(f: File) {
        val p = f.toPath()
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(p, object : SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: java.nio.file.Path, exc: IOException?): FileVisitResult { Files.delete(dir); return FileVisitResult.CONTINUE }
        })
    }

    override fun recover(): Recovery = synchronized(lock) {
        val open = journal.incomplete().filter { it.opId.startsWith("look-") }
        val wanted = refs("look.wanted").firstOrNull()
        // a partial download of a wanted install may be resumed by the user; everything else goes
        val partials = if (wanted != null) layout.downloads.listFiles { f -> f.name.startsWith("look-") && f.name.endsWith(".part") }?.map { it.name.removeSuffix(".part") }?.toSet().orEmpty() else emptySet()
        val before = leftoverBytes()
        cleanupAfterInstall(null, keepPartialFor = partials)
        for (o in open) journal.abort(o.opId, "recovered after an interruption")
        if (open.isNotEmpty() && wanted == null) runCatching { store.update { it.with("look.wanted", null) } }
        working = loadCommitted()
        Recovery(before - leftoverBytes(), open.map { it.name }, wanted, previewLeftList())
    }

    private fun previewLeftList(): List<OptionRef> = (refs("look.preview") - committedRefs(loadCommitted())).toList().sortedBy { it.toString() }

    // --- commit, revert, skip ------------------------------------------------------------------------------------------------------

    override fun commit(keepForLater: Set<OptionRef>, listener: LookListener): CommitResult = op {
        try {
            syncData()
            val sel = working
            persist(sel)
            val r = applyToGuest(sel, preview = false)   // not a preview: the guest writes look.conf
            store.update { it.with("look.done", "1").with("look.skipped", null) }
            previewActive = false
            val res = finishPreviewInstalls(sel, keepForLater, listener)
            chromeFor(listener, r)
            if (!r.ok && r.error?.kind != LookErrorKind.GUEST) CommitResult(false, error = r.error) else res
        } catch (e: Throwable) { CommitResult(false, error = toError(e)) }
    }

    override fun revert(keepForLater: Set<OptionRef>, listener: LookListener): CommitResult = op {
        try {
            working = loadCommitted(); previewActive = false
            guestUser("revert --live")
            val res = finishPreviewInstalls(working, keepForLater, listener)
            chromeFor(listener, SelectResult(true, AppliedState.APPLIED_LIVE))
            res
        } catch (e: Throwable) { CommitResult(false, error = toError(e)) }
    }

    override fun skip(listener: LookListener): CommitResult = op {
        try {
            syncData()
            working = LookSelection()
            persist(working)
            val r = applyToGuest(working, preview = false)
            store.update { it.with("look.skipped", "1").with("look.done", null) }
            previewActive = false
            val res = finishPreviewInstalls(working, emptySet(), listener)
            chromeFor(listener, r)
            res
        } catch (e: Throwable) { CommitResult(false, error = toError(e)) }
    }

    /** Options installed since the last commit that the final selection does not use: removed unless the user said keep them. */
    private fun finishPreviewInstalls(final: LookSelection, keep: Set<OptionRef>, listener: LookListener): CommitResult {
        val previewed = refs("look.preview")
        val used = committedRefs(final)
        val unused = previewed - used
        val toRemove = unused - keep
        val kept = unused.intersect(keep)
        // everything stays recorded as installed except what is removed now
        removeNow(toRemove.toList(), listener)
        store.update { it.with("look.preview", null) }
        return CommitResult(true, removed = toRemove.toList(), kept = kept.toList())
    }

    // --- removal -------------------------------------------------------------------------------------------------------------------

    override fun removable(): List<OptionView> {
        val selected = committedRefs(working) + committedRefs(loadCommitted())
        return areas().flatMap { it.options }.filter { it.install == InstallState.INSTALLED && it.option.needsInstall && it.ref !in selected && it.ref in installedRefs() }
    }

    override fun previewedUnused(): List<OptionView> {
        val previewed = refs("look.preview"); val used = committedRefs(working)
        return areas().flatMap { it.options }.filter { it.ref in previewed && it.ref !in used }
    }

    override fun remove(options: List<OptionRef>, listener: LookListener) { op { removeNow(options, listener) } }

    private fun removeNow(refsToRemove: List<OptionRef>, listener: LookListener) {
        val selected = committedRefs(working) + committedRefs(loadCommitted())
        val targets = refsToRemove.filter { it !in selected }.mapNotNull { catalog.option(it) }.filter { it.needsInstall && it.ref in installedRefs() }
        if (targets.isEmpty()) return
        val opId = "look-remove-${clock()}"
        journal.begin(opId, "look remove ${targets.joinToString(" ") { it.ref.toString() }}")
        try {
            val st = store.load()
            val remainingInstalled = installedRefs() - targets.map { it.ref }.toSet()
            val stillNeeded = protectedPackages() + remainingInstalled.flatMap { r -> (st.get("look.pkgs.${r.area}.${r.id}")?.split(',') ?: catalog.option(r)?.packages.orEmpty()) } +
                catalog.allOptions.filter { it.builtin }.flatMap { it.packages }
            for (o in targets) {
                progress(listener, o.ref, LookStage.CLEANING, "Removing ${o.title}")
                journal.step(opId, "REMOVE ${o.ref}")
                val pkgs = (st.get("look.pkgs.${o.area}.${o.id}")?.split(',') ?: o.packages).filter { it.isNotEmpty() && it !in stillNeeded }
                if (pkgs.isNotEmpty()) { val r = guestRoot(GuestScripts.releasePackages(pkgs, snapshot)); if (!r.ok) throw LookFailure(AptOutput.classify(r.output)) }
                for (d in o.downloads) {
                    val entries = st.get("look.files.${o.area}.${o.id}")?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
                    if (entries.isNotEmpty()) guestRoot(LookScripts.removeEntries(d.guestDir, entries), 300)
                }
                store.update { s ->
                    s.with("look.installed", refValue(refs("look.installed") - o.ref)).with("look.preview", refValue(refs("look.preview") - o.ref))
                        .with("look.pkgs.${o.area}.${o.id}", null).with("look.files.${o.area}.${o.id}", null)
                }
            }
            cleanupAfterInstall(null, emptySet())
            journal.commit(opId)
        } catch (e: Throwable) { journal.abort(opId, e.message ?: e.javaClass.simpleName); throw e }
    }

    // --- repair ---------------------------------------------------------------------------------------------------------------------

    override fun repair(listener: LookListener) { op {
        syncData()
        val inst = installedRefs().mapNotNull { catalog.option(it) }
        val broken = inst.filter { o -> o.packages.any { !dpkgInstalled(it) } || (o.downloads.isNotEmpty() && o.recipe["check"]?.let { !File(layout.rootfs, it.removePrefix("/")).exists() } == true) }
        if (broken.isNotEmpty()) ensureInstalled(broken, listener)
        cleanLeftoversLocked()
        if (store.load().get("look.done") == "1" || store.load().get("look.skipped") == "1") applyToGuest(loadCommitted(), preview = true)
    } }

    private fun cleanLeftoversLocked() = cleanupAfterInstall(null, emptySet())
}

/** Doctor check `look-cache`: leftovers of fetching (apt archives, downloads, staging). The fix is [LookEngine.cleanLeftovers]. */
fun lookCacheCheck(engine: LookEngine): Check = Check {
    val b = engine.leftoverBytes()
    if (b == 0L) CheckResult("look-cache", Status.OK, "no leftovers of look downloads")
    else CheckResult("look-cache", Status.WARN, "${b / (1024 * 1024)} MB of leftovers from look downloads; Settings > Doctor > Clean up removes them")
}
