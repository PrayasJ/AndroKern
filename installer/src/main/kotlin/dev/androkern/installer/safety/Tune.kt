package dev.androkern.installer.safety

import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import java.io.File

/**
 * `doctor tune`: advice about the guest's package manager, from files in the rootfs only (no network, no process).
 * Each item says what is wrong, why it matters and the one command that fixes it.
 */
object Tune {
    /** Debian major versions the app's guest scripts were written and tested for (13 is the catalog's). Outside: it may work, nobody checked. */
    val SUPPORTED_DEBIAN = 12..13
    const val APT_STALE_DAYS = 14L

    data class Advice(val id: String, val severity: Status, val message: String, val command: String? = null)

    fun advise(layout: Layout, nowMs: Long): List<Advice> {
        val out = ArrayList<Advice>()
        if (!File(layout.rootfs, ".androkern-extracted").exists()) return out // no guest yet: nothing to tune

        // 1. Is this a Debian the guest scripts know?
        val osr = parseOsRelease(File(layout.rootfs, "etc/os-release").takeIf { it.isFile }?.readText())
        val id = osr["ID"]; val ver = osr["VERSION_ID"]?.substringBefore('.')?.toIntOrNull()
        if (id != "debian") out += Advice("pm-compat", Status.WARN, "The guest reports ID=${id ?: "unknown"}; the setup scripts are written for Debian and may fail.")
        else if (ver == null) out += Advice("pm-compat", Status.WARN, "Debian version not recognised (VERSION_ID=${osr["VERSION_ID"]}); expected $SUPPORTED_DEBIAN.")
        else if (ver !in SUPPORTED_DEBIAN) out += Advice("pm-compat", Status.WARN, "Debian $ver is outside the tested range $SUPPORTED_DEBIAN; package names and apt options used by the add-ons may differ.")
        if (!File(layout.rootfs, "var/lib/dpkg/status").isFile) out += Advice("dpkg-db", Status.FAIL, "The package database (/var/lib/dpkg/status) is missing; apt cannot work. Restore from a backup or reinstall.")

        // 2. A killed dpkg leaves journal files; apt then refuses everything until it is finished.
        val updates = File(layout.rootfs, "var/lib/dpkg/updates").listFiles { f -> f.isFile && f.name.all { it.isDigit() } }.orEmpty()
        if (updates.isNotEmpty()) out += Advice("dpkg-interrupted", Status.WARN, "A package installation was interrupted (dpkg left ${updates.size} unfinished change(s)). apt will refuse to work until it is completed.", "sudo dpkg --configure -a")

        // 3. Package lists.
        val lists = File(layout.rootfs, "var/lib/apt/lists").listFiles { f -> f.isFile && (f.name.endsWith("_Packages") || f.name.endsWith("_Packages.gz") || f.name.endsWith("_Packages.xz") || f.name.endsWith("_InRelease") || f.name.endsWith("_Release")) }.orEmpty()
        val newest = lists.maxOfOrNull { it.lastModified() }
        if (lists.isEmpty()) out += Advice("apt-update", Status.WARN, "The package lists are empty, so installing anything by name will fail.", "sudo apt update")
        else if (newest != null && nowMs - newest > APT_STALE_DAYS * 86_400_000L)
            out += Advice("apt-update", Status.WARN, "The package lists are ${(nowMs - newest) / 86_400_000L} days old; installs may fetch outdated versions or fail with 404.", "sudo apt update && sudo apt upgrade")
        return out
    }

    fun parseOsRelease(text: String?): Map<String, String> = text.orEmpty().lines().mapNotNull { l ->
        val i = l.indexOf('='); if (i <= 0 || l.startsWith("#")) return@mapNotNull null
        l.substring(0, i).trim() to l.substring(i + 1).trim().removeSurrounding("\"").removeSurrounding("'")
    }.toMap()

    /** One check per advice item (or an OK line), so the doctor report and the settings screen show them without extra UI. */
    fun checks(layout: Layout, @Suppress("UNUSED_PARAMETER") store: StateStore, nowMs: () -> Long): List<Check> = listOf(
        Check {
            val a = advise(layout, nowMs())
            if (a.isEmpty()) CheckResult("tune", Status.OK, "package manager looks fine")
            else CheckResult("tune", a.maxOf { it.severity }, a.joinToString(" ") { it.message + (it.command?.let { c -> " Run: $c" } ?: "") })
        },
    )

    /** Multi-line text for `doctor tune` output (bug report, settings). */
    fun render(advice: List<Advice>): String =
        if (advice.isEmpty()) "No tuning advice: the package manager looks healthy."
        else advice.joinToString("\n") { "[${it.severity}] ${it.id}: ${it.message}" + (it.command?.let { c -> "\n        fix: $c" } ?: "") }
}
