package dev.androkern.installer

import dev.androkern.installer.catalog.Addon
import dev.androkern.installer.exec.CommandRunner
import dev.androkern.installer.guest.GuestScripts
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.guest.ProotConfig
import java.io.File

enum class AddonStage(val title: String) { PREFLIGHT("Checking space"), PACKAGES("Installing packages"), FINALIZE("Finishing") }

interface AddonEvents {
    fun stageStarted(stage: AddonStage) {}
    fun line(text: String) {}
}

class AddonException(message: String) : Exception(message)

/**
 * Installs or removes an optional add-on (such as the XFCE desktop) on top of a finished base install.
 * Install is one idempotent apt transaction (rerunning after a failure or kill just continues), and the state key
 * `addon.<id>=done` is written only after it succeeded. Removal purges only packages that the add-on added: anything the
 * base system or the chosen shell needs ([keep]) stays, and `home/` is never touched.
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
) {
    private val proot get() = ProotConfig(nativeLibDir, layout)
    private val key = "addon.${addon.id}"
    private val snapshot get() = "/var/lib/androkern/${addon.id}.manual-before"
    private val removalMarker get() = "/var/lib/androkern/${addon.id}.removal-done"
    private val removalMarkerFile get() = File(layout.rootfs, removalMarker.removePrefix("/"))

    val isInstalled: Boolean get() = store.load().get(key) == "done"

    /** State key holding the package list the add-on was last installed or repaired with (comma separated, sorted). */
    private val packagesKey = "component.${addon.id}.packages"
    private val baseInstalled: Boolean get() = store.load().get("install.base") == "done"

    fun install() {
        if (!baseInstalled) throw AddonException("Install the base system first.")
        if (isInstalled) return
        store.requireWritable()
        val op = "addon-install-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "install add-on ${addon.id}")
        try {
            events.stageStarted(AddonStage.PREFLIGHT)
            val needMb = addon.diskMb.toLong() + 200
            val haveMb = freeBytes() / (1024 * 1024)
            if (haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)

            events.stageStarted(AddonStage.PACKAGES); journal.step(op, AddonStage.PACKAGES.name)
            // apt marks an already-installed library as "manual" when it is named in an install command, so remember what
            // was manual before; removal needs it to put the marks back. Kept inside the rootfs so it travels with it.
            guestRoot("set -eu\nmkdir -p /var/lib/androkern\n[ -f $snapshot ] || apt-mark showmanual | sort > $snapshot\n" + GuestScripts.aptInstall(addon.packages))

            events.stageStarted(AddonStage.FINALIZE); journal.step(op, AddonStage.FINALIZE.name)
            writeFiles()
            store.update { it.with(key, "done").with("component.${addon.id}", addon.version.toString()).with(packagesKey, packageList()) }
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    private fun packageList(): String = addon.packages.distinct().sorted().joinToString(",")

    /**
     * Packages the current catalog lists that the installed add-on does not have yet. An install made before the package
     * list was recorded has no record, so everything counts as possibly missing: one idempotent apt run settles it
     * (apt skips what is installed) and records the list.
     */
    fun missingPackages(): List<String> {
        if (!isInstalled) return emptyList()
        val recorded = store.load().get(packagesKey)?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: return addon.packages.distinct()
        return addon.packages.distinct().filter { it !in recorded }
    }

    /** True when an installed add-on needs [repair]: a newer catalog asks for packages it does not have. */
    fun needsRepair(): Boolean = missingPackages().isNotEmpty()

    /** True when [missingPackages] comes from a missing record rather than a known difference (shown as a softer message). */
    fun repairIsUnverified(): Boolean = isInstalled && store.load().get(packagesKey) == null

    /**
     * Brings an installed add-on up to the catalog: installs only the missing packages (one idempotent apt transaction, so
     * a failure or kill just continues the next time), refreshes the scripts, then records the package list. Same stages
     * and events as [install]; the free-space check scales with the number of packages added instead of the whole add-on.
     */
    fun repair() {
        if (!isInstalled) throw AddonException("The desktop is not installed.")
        store.requireWritable()
        val missing = missingPackages()
        if (missing.isEmpty()) { syncFiles(); return }
        val op = "addon-repair-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "repair add-on ${addon.id}: ${missing.joinToString(" ")}")
        try {
            events.stageStarted(AddonStage.PREFLIGHT)
            // Firefox ESR alone is about 250 MB installed; the generic 40 MB per package would let a nearly full disk start it.
            val needMb = 200L + minOf(addon.diskMb, missing.size * 40 + (if ("firefox-esr" in missing) 250 else 0)).toLong()
            val haveMb = freeBytes() / (1024 * 1024)
            if (haveMb < needMb) throw InsufficientSpaceException(needMb, haveMb)

            events.stageStarted(AddonStage.PACKAGES); journal.step(op, AddonStage.PACKAGES.name)
            guestRoot("set -eu\nmkdir -p /var/lib/androkern\n[ -f $snapshot ] || apt-mark showmanual | sort > $snapshot\n" + GuestScripts.aptInstall(missing))

            events.stageStarted(AddonStage.FINALIZE); journal.step(op, AddonStage.FINALIZE.name)
            writeFiles()
            store.update { it.with("component.${addon.id}", addon.version.toString()).with(packagesKey, packageList()) }
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    fun remove() {
        if (!isInstalled) return
        store.requireWritable()
        val op = "addon-remove-${addon.id}-${System.currentTimeMillis()}"
        journal.begin(op, "remove add-on ${addon.id}")
        try {
            // Mark the add-on's packages "auto" (unless they were manual before it, or the base needs them) and let apt
            // remove whatever nothing depends on any more. Nothing is purged by name, so core libraries and anything the
            // user installed later stay; apt itself refuses a removal that would break dependencies.
            val toAuto = addon.packages.filter { it !in keep }
            // The script's last acts are: leave a completion marker, then delete the pre-install snapshot. A kill between the
            // script and the state update below therefore leaves the marker (and no snapshot): the guest part is done and is
            // not run again (it would refuse: "no pre-install snapshot"), only the host-side cleanup is finished.
            val guestDone = !File(layout.rootfs, snapshot.removePrefix("/")).exists() && removalMarkerFile.exists()
            if (!guestDone) guestRoot(
                "set -eu\nexport DEBIAN_FRONTEND=noninteractive\n" +
                    "[ -f $snapshot ] || { echo 'no pre-install snapshot; refusing to guess what to remove' >&2; exit 1; }\n" +
                    "for p in ${toAuto.joinToString(" ")}; do grep -qx \"\$p\" $snapshot || apt-mark auto \"\$p\" >/dev/null || true; done\n" +
                    "apt-get autoremove --purge -y\napt-get clean\ntouch $removalMarker\nrm -f $snapshot\n")
            removeFiles()
            store.update { it.with(key, null).with("component.${addon.id}", null).with(packagesKey, null) }
            removalMarkerFile.delete()
            journal.commit(op)
        } catch (e: Throwable) {
            journal.abort(op, e.message ?: e.javaClass.simpleName)
            throw e
        }
    }

    /**
     * Rewrites the add-on's shipped files when they differ from the ones the app carries (an app update must reach the
     * scripts without reinstalling packages). Compares content, not just [Addon.version], so a changed script is never
     * missed. Cheap and idempotent; call it at startup. Returns true if it wrote.
     */
    fun syncFiles(): Boolean {
        if (!isInstalled || addon.files.isEmpty()) return false
        val upToDate = addon.files.all { f -> File(layout.rootfs, f.dest.removePrefix("/")).let { it.isFile && it.readText() == f.content } }
        if (upToDate && store.load().get("component.${addon.id}") == addon.version.toString()) return false
        if (!upToDate) writeFiles()
        store.update { it.with("component.${addon.id}", addon.version.toString()) }
        return true
    }

    /** Written from the host into the rootfs (atomic rename), so a kill mid-write never leaves a half script. */
    private fun writeFiles() {
        for (f in addon.files) {
            val target = File(layout.rootfs, f.dest.removePrefix("/"))
            target.parentFile!!.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            tmp.writeText(f.content)
            tmp.setReadable(true, false); tmp.setWritable(true, true); tmp.setExecutable(f.executable, false)
            if (!tmp.renameTo(target)) { tmp.delete(); throw AddonException("could not write ${f.dest}") }
        }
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

    private fun guestRoot(script: String) {
        val r = runner.run(Proot.asRoot(proot, listOf("/bin/bash", "-c", script)), null, 3600) { events.line(it) }
        if (!r.ok) throw AddonException("guest command exited ${r.exitCode}: ${r.output.takeLast(300)}")
    }
}
