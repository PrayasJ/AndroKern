package dev.androkern.installer.migrate

import java.io.File

/**
 * "Package list only" migration: the manually installed packages of the guest, read straight from dpkg's files (no guest
 * process needed). Format: one `name<TAB>install` per line (the `dpkg --set-selections` format), so the new device can feed
 * it to `dpkg --set-selections` and `apt-get dselect-upgrade`, or just `apt install` the names.
 */
object PackageList {
    fun fromDpkg(status: String, extendedStates: String): String {
        val auto = HashSet<String>()
        var pkg: String? = null
        for (l in extendedStates.lineSequence()) {
            if (l.startsWith("Package: ")) pkg = l.removePrefix("Package: ").trim()
            else if (l.startsWith("Auto-Installed: 1")) pkg?.let { auto += it }
        }
        val out = ArrayList<String>()
        for (stanza in status.split("\n\n")) {
            var name: String? = null; var installed = false
            for (l in stanza.lineSequence()) {
                if (l.startsWith("Package: ")) name = l.removePrefix("Package: ").trim()
                else if (l.startsWith("Status: ")) installed = l.endsWith(" installed") && l.contains(" ok ")
            }
            if (name != null && installed && name !in auto) out += name
        }
        return out.sorted().joinToString("") { "$it\tinstall\n" }
    }

    fun fromRootfs(rootfs: File): String = try {
        val st = File(rootfs, "var/lib/dpkg/status"); val ex = File(rootfs, "var/lib/apt/extended_states")
        if (st.isFile) fromDpkg(st.readText(), if (ex.isFile) ex.readText() else "") else ""
    } catch (_: java.io.IOException) { "" }
}
