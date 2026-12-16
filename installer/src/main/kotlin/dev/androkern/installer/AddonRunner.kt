package dev.androkern.installer

import dev.androkern.installer.catalog.Addon
import dev.androkern.installer.catalog.App
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.GuestScripts
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.guest.ProotConfig
import dev.androkern.installer.net.Downloader
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/** [APPS] only runs when a chosen app comes as a downloaded tarball (Zed); the others come through apt in [PACKAGES]. */
enum class AddonStage(val title: String) { PREFLIGHT("Checking space"), PACKAGES("Installing packages"), APPS("Downloading apps"), FINALIZE("Finishing") }

interface AddonEvents {
    fun stageStarted(stage: AddonStage) {}
    fun line(text: String) {}
    fun progress(done: Long, total: Long) {}
}

class AddonException(message: String) : Exception(message)

/**
 * Installs or removes an optional add-on (such as the XFCE desktop) on top of a finished base install, together with the
 * optional [apps] (browsers, code editors) the user chose.
 *
 * Install is one idempotent apt transaction (rerunning after a failure or kill just continues), and the state key
 * `addon.<id>=done` is written only after it succeeded. Removal purges only packages that the add-on added: anything the
 * base system or the chosen shell needs ([keep]) stays, and `home/` is never touched.
 *
 * The chosen apps are the state key `addon.<id>.apps` (sorted ids, comma separated; an empty value means "none"). It is the
 * only thing that decides which app packages count as part of the add-on: [repair] and [missingPackages] look at the
 * core packages plus the packages of the chosen apps, so an app the user did not choose is never installed again. An install
 * from before the choice existed has no key and stands for [LEGACY_APPS] (Firefox, which it always had).
 */
class AddonRunner(
    private val layout: Layout,
    private val store: StateStore,
    private val journal: Journal,
    private val addon: Addon,
    /** Packages of the base system and the user's shell: never removed with the add-on. */
    private val keep: Set<String>,
    private val nativeLibDir: File,
    private val runner: CommandRunner,
    private val events: AddonEvents = object : AddonEvents {},
    private val freeBytes: () -> Long = { layout.root.usableSpace },
    /** Every app the catalog offers (`Catalog.apps`). Empty means the add-on has no optional apps. */
    private val apps: List<App> = emptyList(),
    private val downloader: Downloader = Downloader(),
    private val cancelled: () -> Boolean = { false },
) {
    companion object {
        /** What an install made before the app choice existed contains. */
        val LEGACY_APPS: Set<String> = setOf("firefox")
        /** What the setup offers pre-selected. */
        val DEFAULT_APPS: Set<String> = LEGACY_APPS
    }

    private val proot get() = ProotConfig(nativeLibDir, layout)
    private val key = "addon.${addon.id}"
    private val appsKey = "addon.${addon.id}.apps"
    private val snapshot get() = "/var/lib/androkern/${addon.id}.manual-before"
    private val removalMarker get() = "/var/lib/androkern/${addon.id}.removal-done"
    private val removalMarkerFile get() = File(layout.rootfs, removalMarker.removePrefix("/"))

    val isInstalled: Boolean get() = store.load().get(key) == "done"

    /** State key holding the package list the add-on was last installed or repaired with (comma separated, sorted). */
    private val packagesKey = "component.${addon.id}.packages"
    private fun tarballKey(app: App) = "component.app.${app.id}"
    private val baseInstalled: Boolean get() = store.load().get("install.base") == "done"

    // --- the app choice ------------------------------------------------------------------------------------------------

    /** Ids the state names, known or not (an unknown one comes from a newer app version and is carried along untouched). */
    private fun recordedAppIds(): Set<String> {
        val v = store.load().get(appsKey) ?: return if (isInstalled) LEGACY_APPS else emptySet()
        return v.split(',').filter { it.isNotEmpty() }.toSet()
    }

    /** The apps the user chose (and that this catalog knows). */
    fun selectedApps(): Set<String> = recordedAppIds().filter { id -> apps.any { it.id == id } }.toSet()

    private fun appsOf(ids: Set<String>): List<App> = apps.filter { it.id in ids }

    private fun requireKnown(ids: Set<String>) {
        val unknown = ids.filter { id -> apps.none { it.id == id } }
        if (unknown.isNotEmpty()) throw AddonException("Unknown app: ${unknown.joinToString()}")
    }

    private fun appsValue(selected: Set<String>): String = (selected + recordedAppIds().filter { id -> apps.none { it.id == id } }).sorted().joinToString(",")

    /** The add-on's own packages plus those of the chosen apps: what an up-to-date install has. */
    fun effectivePackages(selected: Set<String> = selectedApps()): List<String> =
        (addon.packages + appsOf(selected).flatMap { it.packages }).distinct()

    private fun packageList(selected: Set<String> = selectedApps()): String = effectivePackages(selected).sorted().joinToString(",")

    // --- install -------------------------------------------------------------------------------------------------------

    /** Installs the add-on with the chosen [chosen] apps (default: Firefox, as before apps were a choice). */
    fun install(chosen: Set<String> = DEFAULT_APPS) {
        if (!baseInstalled) throw AddonException("Install the base system first.")
        if (isInstalled) return
        requireKnown(chosen)
        store.requireWritable()
        val selected = chosen.filter { id -> apps.any { it.id == id } }.toSet()
        val chosenApps = appsOf(selected)
        val op = "addon-install-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "install add-on ${addon.id} apps=${selected.sorted().joinToString(",")}")
        try {
            events.stageStarted(AddonStage.PREFLIGHT)
            val needMb = addon.diskMb.toLong() + chosenApps.sumOf { appNeedMb(it) } + 200
            val haveMb = freeBytes() / (1024 * 1024)
            if (haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)

            events.stageStarted(AddonStage.PACKAGES); journal.step(op, AddonStage.PACKAGES.name)
            writeAppFiles(chosenApps)
            // apt marks an already-installed library as "manual" when it is named in an install command, so remember what
            // was manual before; removal needs it to put the marks back. Kept inside the rootfs so it travels with it.
            guestRoot("set -eu\nmkdir -p /var/lib/androkern\n[ -f $snapshot ] || apt-mark showmanual | sort > $snapshot\n" +
                GuestScripts.aptInstall(effectivePackages(selected), chosenApps.flatMap { it.preseed }.distinct()))
            installTarballs(op, chosenApps)

            events.stageStarted(AddonStage.FINALIZE); journal.step(op, AddonStage.FINALIZE.name)
            writeFiles()
            store.update { s ->
                var n = s.with(key, "done").with("component.${addon.id}", addon.version.toString()).with(packagesKey, packageList(selected)).with(appsKey, appsValue(selected))
                for (a in chosenApps) a.tarball?.let { n = n.with(tarballKey(a), it.version) }
                n
            }
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    /** Disk the app needs while it is being installed: its installed size plus, for a tarball, the download. */
    private fun appNeedMb(a: App): Long = a.diskMb.toLong() + (a.tarball?.let { it.size / (1024 * 1024) + 1 } ?: 0L)

    // --- repair --------------------------------------------------------------------------------------------------------

    /**
     * Packages the current catalog lists (core + chosen apps) that the installed add-on does not have yet. An install made
     * before the package list was recorded has no record, so everything counts as possibly missing: one idempotent apt run
     * settles it (apt skips what is installed) and records the list.
     */
    fun missingPackages(): List<String> {
        if (!isInstalled) return emptyList()
        val wanted = effectivePackages()
        val recorded = store.load().get(packagesKey)?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: return wanted
        return wanted.filter { it !in recorded }
    }

    /** Chosen tarball apps that are not installed at the catalog's version (never installed, interrupted, or a newer pin). */
    fun staleTarballApps(): List<App> {
        if (!isInstalled) return emptyList()
        val st = store.load()
        return appsOf(selectedApps()).filter { a ->
            val t = a.tarball ?: return@filter false
            st.get(tarballKey(a)) != t.version || !File(layout.rootfs, "${t.extractRel}/${t.check}").isFile
        }
    }

    /** True when an installed add-on needs [repair]: a newer catalog asks for packages or app versions it does not have. */
    fun needsRepair(): Boolean = missingPackages().isNotEmpty() || staleTarballApps().isNotEmpty()

    /** True when [missingPackages] comes from a missing record rather than a known difference (shown as a softer message). */
    fun repairIsUnverified(): Boolean = isInstalled && store.load().get(packagesKey) == null

    /**
     * Brings an installed add-on up to the catalog: installs only the missing packages (one idempotent apt transaction, so
     * a failure or kill just continues the next time), refreshes the scripts, then records the package list. Same stages
     * and events as [install]; the free-space check scales with the number of packages added instead of the whole add-on.
     * Apps the user did not choose are not part of the catalog view here, so they are never installed.
     */
    fun repair() {
        if (!isInstalled) throw AddonException("The desktop is not installed.")
        store.requireWritable()
        val missing = missingPackages()
        val stale = staleTarballApps()
        if (missing.isEmpty() && stale.isEmpty()) { syncFiles(); return }
        val selected = selectedApps()
        val chosenApps = appsOf(selected)
        val op = "addon-repair-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "repair add-on ${addon.id}: ${(missing + stale.map { it.id }).joinToString(" ")}")
        try {
            events.stageStarted(AddonStage.PREFLIGHT)
            // An app is much bigger than the generic 40 MB per package: add its real size when one of its packages is missing.
            val appExtra = chosenApps.filter { a -> a.packages.any { it in missing } && a.tarball == null }.sumOf { it.diskMb.toLong() } +
                stale.sumOf { appNeedMb(it) }
            val cap = addon.diskMb.toLong() + chosenApps.sumOf { it.diskMb.toLong() }
            val needMb = 200L + minOf(cap, missing.size * 40L + appExtra)
            val haveMb = freeBytes() / (1024 * 1024)
            if (haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)

            events.stageStarted(AddonStage.PACKAGES); journal.step(op, AddonStage.PACKAGES.name)
            writeAppFiles(chosenApps)
            if (missing.isNotEmpty()) guestRoot("set -eu\nmkdir -p /var/lib/androkern\n[ -f $snapshot ] || apt-mark showmanual | sort > $snapshot\n" +
                GuestScripts.aptInstall(missing, chosenApps.filter { a -> a.packages.any { it in missing } }.flatMap { it.preseed }.distinct()))
            installTarballs(op, stale)

            events.stageStarted(AddonStage.FINALIZE); journal.step(op, AddonStage.FINALIZE.name)
            writeFiles()
            store.update { s ->
                var n = s.with("component.${addon.id}", addon.version.toString()).with(packagesKey, packageList(selected))
                for (a in stale) a.tarball?.let { n = n.with(tarballKey(a), it.version) }
                n
            }
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    // --- changing the app choice later ---------------------------------------------------------------------------------

    /**
     * Makes the installed apps exactly [desired]: installs the ones that are new and removes the ones that were dropped.
     * Removal hands the app's packages back to apt (what other chosen apps or the add-on still need stays) and deletes the
     * app's repository entry, key and unpacked files; the user's home (profiles, settings, projects) is never touched.
     * Idempotent: a kill in the middle is finished by calling it again with the same set.
     */
    fun setApps(desired: Set<String>) {
        if (!isInstalled) throw AddonException("The desktop is not installed.")
        requireKnown(desired)
        store.requireWritable()
        val current = selectedApps()
        val add = desired - current
        val drop = current - desired
        if (add.isEmpty() && drop.isEmpty()) return
        val op = "addon-apps-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "apps of ${addon.id}: +${add.sorted().joinToString(",")} -${drop.sorted().joinToString(",")}")
        try {
            events.stageStarted(AddonStage.PREFLIGHT)
            val addApps = appsOf(add)
            val needMb = 200L + addApps.sumOf { appNeedMb(it) }
            val haveMb = freeBytes() / (1024 * 1024)
            if (addApps.isNotEmpty() && haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)

            events.stageStarted(AddonStage.PACKAGES); journal.step(op, AddonStage.PACKAGES.name)
            if (drop.isNotEmpty()) removeApps(appsOf(drop), stillWanted = appsOf(desired))
            if (addApps.isNotEmpty()) {
                writeAppFiles(addApps)
                val pkgs = addApps.flatMap { it.packages }.distinct()
                if (pkgs.isNotEmpty()) guestRoot("set -eu\nmkdir -p /var/lib/androkern\n[ -f $snapshot ] || apt-mark showmanual | sort > $snapshot\n" +
                    GuestScripts.aptInstall(pkgs, addApps.flatMap { it.preseed }.distinct()))
                installTarballs(op, addApps)
            }

            events.stageStarted(AddonStage.FINALIZE); journal.step(op, AddonStage.FINALIZE.name)
            store.update { s ->
                var n = s.with(appsKey, appsValue(desired)).with(packagesKey, packageList(desired))
                for (a in addApps) a.tarball?.let { n = n.with(tarballKey(a), it.version) }
                for (a in appsOf(drop)) if (a.tarball != null) n = n.with(tarballKey(a), null)
                n
            }
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    /** Convenience for the UI: [selectedApps] plus [id] / minus [id]. */
    fun addApp(id: String) = setApps(selectedApps() + id)
    fun removeApp(id: String) = setApps(selectedApps() - id)

    /** Guest and host side of dropping [dropped]; [stillWanted] are the apps that stay (their packages are not released). */
    private fun removeApps(dropped: List<App>, stillWanted: List<App>) {
        val release = dropped.flatMap { it.packages }.distinct()
            .filter { it !in keep && it !in addon.packages && stillWanted.none { w -> it in w.packages } }
        if (release.isNotEmpty()) guestRoot(GuestScripts.releasePackages(release, snapshot))
        deleteAppFiles(dropped)
    }

    // --- removal of the whole add-on -----------------------------------------------------------------------------------

    fun remove() {
        if (!isInstalled) return
        store.requireWritable()
        val installedApps = appsOf(selectedApps())
        val op = "addon-remove-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "remove add-on ${addon.id}")
        try {
            // Mark the add-on's packages "auto" (unless they were manual before it, or the base needs them) and let apt
            // remove whatever nothing depends on any more. Nothing is purged by name, so core libraries and anything the
            // user installed later stay; apt itself refuses a removal that would break dependencies.
            val toAuto = effectivePackages().filter { it !in keep }
            // The script's last acts are: leave a completion marker, then delete the pre-install snapshot. A kill between the
            // script and the state update below therefore leaves the marker (and no snapshot): the guest part is done and is
            // not run again (it would refuse: "no pre-install snapshot"), only the host-side cleanup is finished.
            val guestDone = !File(layout.rootfs, snapshot.removePrefix("/")).exists() && removalMarkerFile.exists()
            if (!guestDone) guestRoot(GuestScripts.releasePackages(toAuto, snapshot) + "touch $removalMarker\nrm -f $snapshot\n")
            deleteAppFiles(installedApps)
            removeFiles()
            store.update { s ->
                var n = s.with(key, null).with("component.${addon.id}", null).with(packagesKey, null).with(appsKey, null)
                for (a in installedApps) if (a.tarball != null) n = n.with(tarballKey(a), null)
                n
            }
            removalMarkerFile.delete()
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    // --- shipped files ---------------------------------------------------------------------------------------------------

    /**
     * Rewrites the add-on's shipped files when they differ from the ones the app carries (an app update must reach the
     * scripts without reinstalling packages). Compares content, not just [Addon.version], so a changed script is never
     * missed. Also refreshes the repository entries and keys of the chosen apps. Cheap and idempotent; call it at startup.
     * Returns true if it wrote.
     */
    fun syncFiles(): Boolean {
        if (!isInstalled || addon.files.isEmpty()) return false
        val upToDate = addon.files.all { f -> File(layout.rootfs, f.dest.removePrefix("/")).let { it.isFile && it.readText() == f.content } }
        val chosen = appsOf(selectedApps())
        val appFilesUpToDate = appFiles(chosen).all { (dest, content) -> File(layout.rootfs, dest.removePrefix("/")).let { it.isFile && it.readText() == content } }
        if (upToDate && appFilesUpToDate && store.load().get("component.${addon.id}") == addon.version.toString()) return false
        if (!appFilesUpToDate) writeAppFiles(chosen)
        if (!upToDate) writeFiles()
        store.update { it.with("component.${addon.id}", addon.version.toString()) }
        return true
    }

    /** Written from the host into the rootfs (atomic rename), so a kill mid-write never leaves a half script. */
    private fun writeFiles() {
        for (f in addon.files) writeAtomic(f.dest, f.content, f.executable)
    }

    private fun writeAtomic(dest: String, content: String, executable: Boolean = false) {
        val target = File(layout.rootfs, dest.removePrefix("/"))
        target.parentFile!!.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(content)
        tmp.setReadable(true, false); tmp.setWritable(true, true); tmp.setExecutable(executable, false)
        if (!tmp.renameTo(target)) { tmp.delete(); throw AddonException("could not write $dest") }
    }

    /** Guest path to content of the files that belong to [chosen]: repository key, repository entry, vendor defaults. */
    private fun appFiles(chosen: List<App>): Map<String, String> = buildMap {
        for (a in chosen) {
            a.repo?.let { put(it.guestKey, it.keyContent); put(it.guestSources, it.sourcesText) }
            for (f in a.etcFiles) put(f.path, f.content)
        }
    }

    private fun writeAppFiles(chosen: List<App>) { for ((dest, content) in appFiles(chosen)) writeAtomic(dest, content) }

    /** Removes what [writeAppFiles] and [installTarball] put in place for [dropped], then directories that ended up empty. */
    private fun deleteAppFiles(dropped: List<App>) {
        for (dest in appFiles(dropped).keys) File(layout.rootfs, dest.removePrefix("/")).delete()
        for (a in dropped) a.tarball?.let { t ->
            val dir = File(layout.rootfs, t.extractRel)
            deleteTree(dir); deleteTree(File(dir.path + ".prev")); deleteTree(File(layout.rootfs, "opt/androkern-apps/.${a.id}.staging"))
        }
        val appsDir = File(layout.rootfs, "opt/androkern-apps")
        if (appsDir.isDirectory && appsDir.list().isNullOrEmpty()) appsDir.delete()
        val keys = File(layout.rootfs, "opt/androkern/share/keys")
        if (keys.isDirectory && keys.list().isNullOrEmpty()) keys.delete()
    }

    /** Deletes only the files this add-on wrote, then any of their directories that ended up empty (never above /opt). */
    private fun removeFiles() {
        val opt = File(layout.rootfs, "opt")
        for (f in addon.files) {
            var d: File? = File(layout.rootfs, f.dest.removePrefix("/"))
            d!!.delete()
            d = d.parentFile
            while (d != null && d != opt && d.startsWith(opt) && d.list().isNullOrEmpty() && d.delete()) d = d.parentFile
        }
    }

    // --- tarball apps ------------------------------------------------------------------------------------------------------

    private fun installTarballs(op: String, chosen: List<App>) {
        val withTarball = chosen.filter { it.tarball != null }
        if (withTarball.isEmpty()) return
        events.stageStarted(AddonStage.APPS); journal.step(op, AddonStage.APPS.name)
        for (a in withTarball) installTarball(a)
    }

    /**
     * Download (resumable, sha256 + size verified) -> unpack next to the target with Android's tar under proot -> check the
     * expected file is there -> swap with one rename (the old tree goes to `.prev` and is put back if the swap fails).
     */
    private fun installTarball(a: App) {
        val t = a.tarball!!
        val tarball = File(layout.downloads, "app-${a.id}-${t.version}.tar.gz")
        downloader.download(t.url, tarball, t.sha256, t.size, progress = { d, total -> events.progress(d, total) }, cancelled = cancelled)
        val target = File(layout.rootfs, t.extractRel)
        val prev = File(target.path + ".prev")
        val staging = File(layout.rootfs, "opt/androkern-apps/.${a.id}.staging")
        deleteTree(staging); staging.mkdirs()
        try {
            val r = runner.run(Proot.extract(nativeLibDir, layout, tarball, staging), null, 900) { events.line(it) }
            if (!r.ok) throw AddonException("unpacking ${a.name} failed (exit ${r.exitCode}): ${r.output.takeLast(300)}")
            if (!File(staging, t.check).isFile) throw AddonException("The downloaded ${a.name} package is not usable: no ${t.check}")
            deleteTree(prev)
            val hadOld = target.exists()
            if (hadOld) Files.move(target.toPath(), prev.toPath(), StandardCopyOption.ATOMIC_MOVE)
            try {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: Throwable) {
                deleteTree(target)
                if (hadOld) Files.move(prev.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                throw AddonException("could not switch to the new ${a.name}: ${e.message}")
            }
            deleteTree(prev)
        } finally {
            deleteTree(staging)
        }
        tarball.delete()
    }

    /** Deletes a tree without following symbolic links. */
    private fun deleteTree(f: File) {
        val p: Path = f.toPath()
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(p, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { Files.delete(dir); return FileVisitResult.CONTINUE }
        })
    }

    private fun guestRoot(script: String) {
        val r = runner.run(Proot.asRoot(proot, listOf("/bin/bash", "-c", script)), null, 3600) { events.line(it) }
        if (!r.ok) throw AddonException("guest command exited ${r.exitCode}: ${r.output.takeLast(300)}")
    }
}
