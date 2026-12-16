package dev.androkern.app.home

import dev.androkern.app.ui.ThemeSetting
import dev.androkern.installer.Report
import dev.androkern.installer.Status

/*
 * Host-testable logic behind the home shell, the home screen, sessions and settings: layout choice, the copy that depends on
 * state, and the settings categories. The composables only draw what these return (design: PhoneHome, TabletHome,
 * TabletPortraitHome, PhoneSettings, TabletSettings, PhoneSettingsTheme).
 */

/** Left rail only when the window is wide and landscape; a portrait tablet gets the bottom bar and one column (TabletPortraitHome). */
fun useRail(widthDp: Int, heightDp: Int): Boolean = widthDp >= 600 && widthDp > heightDp

/** Roomy padding and two-pane settings from 600 dp, rail or not. */
fun isRoomy(widthDp: Int): Boolean = widthDp >= 600

private fun plural(n: Int, one: String, many: String) = if (n == 1) "$n $one" else "$n $many"

/** "7 passed · 1 warning" (the Doctor row in Settings). */
fun doctorSummary(report: Report): String {
    val ok = report.results.count { it.status == Status.OK }
    val warn = report.results.count { it.status == Status.WARN }
    val fail = report.results.count { it.status == Status.FAIL }
    return buildList {
        add("$ok passed")
        if (warn > 0) add(plural(warn, "warning", "warnings"))
        if (fail > 0) add(plural(fail, "failed", "failed"))
    }.joinToString(" · ")
}

/** The one-line health banner on the wide home screen: "Doctor: all checks passed". */
fun doctorHeadline(report: Report): String {
    val warn = report.results.count { it.status == Status.WARN }
    val fail = report.results.count { it.status == Status.FAIL }
    return when {
        fail > 0 -> "Doctor: ${plural(fail, "problem", "problems")} found"
        warn > 0 -> "Doctor: ${plural(warn, "warning", "warnings")}"
        else -> "Doctor: all checks passed"
    }
}

fun humanSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(java.util.Locale.US, b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "${b shr 20} MB"
    else -> "${b shr 10} KB"
}

/** One storage layer: what it is, how big, and whether an app update replaces it. */
data class StorageLayer(val name: String, val what: String, val bytes: Long, val note: String, val kept: Boolean)

/** The three layers of the design's "Storage layers" card. An app update replaces only the first. */
fun storageLayers(user: String, debianVersion: String, runtime: Long, system: Long, home: Long) = listOf(
    StorageLayer("Runtime", "proot, compositor, GPU driver", runtime, "replaced on update", kept = false),
    StorageLayer("Root filesystem", "Debian $debianVersion and installed packages", system, "replaced on update", kept = false),
    StorageLayer("Your files", "/home/$user, kept outside the system layer", home, "kept on update", kept = true),
)

/** Appearance copy (PhoneSettingsTheme, TabletSettingsTheme): the explanation changes when Follow system is selected. */
fun appearanceNote(setting: ThemeSetting, systemDark: Boolean): String {
    val base = "Dark is the default. Follow system switches with Android\u2019s setting."
    return if (setting == ThemeSetting.SYSTEM) {
        "Android is set to ${if (systemDark) "dark" else "light"} right now, so the app is ${if (systemDark) "dark" else "light"}."
    } else base
}

const val APPEARANCE_SCOPE = "Changes apply at once and only to the app. The Linux desktop keeps its own theme, and the terminal keeps its colors."

/** What each theme option says under its name on the Appearance screen. */
fun appearanceBlurb(opt: ThemeSetting): String = when (opt) {
    ThemeSetting.DARK -> "The default. Easy on the eyes, best on OLED."
    ThemeSetting.LIGHT -> "Brighter, higher contrast in daylight."
    ThemeSetting.SYSTEM -> "Switches with Android\u2019s dark theme setting."
}

/** Settings areas in the design's order (Appearance first). Phones list them as rows that open a page; wide screens show a list and the page side by side. */
enum class SettingsCategory(val title: String) {
    Appearance("Appearance"), Desktop("Desktop"), Files("Files and sharing"), Updates("Updates"), Transfer("Move to another device"),
    KeepRunning("Keep Linux running"), Report("Report"), Doctor("Doctor"), About("About");
}

/** The grey line under each settings row. */
fun settingsSubtitle(cat: SettingsCategory, theme: ThemeSetting, report: Report, versionName: String): String = when (cat) {
    SettingsCategory.Appearance -> theme.label
    SettingsCategory.Desktop -> "Scale and display"
    SettingsCategory.Files -> "Shared folder, import and export, links"
    SettingsCategory.Updates -> "Check for new versions"
    SettingsCategory.Transfer -> "Send or receive this setup"
    SettingsCategory.KeepRunning -> "Notification, battery, background limit"
    SettingsCategory.Report -> "Share diagnostics for a bug report"
    SettingsCategory.Doctor -> doctorSummary(report)
    SettingsCategory.About -> "Version $versionName · GPL-3.0"
}

/** Foot of the rail: "v0.1.0 · schema 1". */
fun railFooter(versionName: String, schema: Int) = "v$versionName · schema $schema"

/** The Sessions header on a wide screen has "Stop all" and "+ New session"; a phone has just "+ New". */
fun newSessionLabel(roomy: Boolean) = if (roomy) "+ New session" else "+ New"

/** Last non-blank lines of a terminal transcript, for the one-line preview on a session card ("❯ make -j8"). */
fun transcriptPreview(transcript: String?, maxLines: Int = 2, maxWidth: Int = 60): List<String> =
    transcript.orEmpty().lines().map { it.trimEnd() }.filter { it.isNotBlank() }.takeLast(maxLines).map { if (it.length > maxWidth) it.take(maxWidth - 1) + "\u2026" else it }

const val SOURCE_URL = "https://github.com/PrayasJ/AndroKern"
const val SOURCE_LABEL = "github.com/PrayasJ/AndroKern"
const val PRIVACY_LINE = "No accounts, no analytics, no tracking. The only network use is downloads you start."

/** The Systems list on the About page: Debian is installed, the rest are planned. */
data class SystemEntry(val letter: String, val name: String, val detail: String, val installed: Boolean)

fun systemsList(debianVersion: String) = listOf(
    SystemEntry("D", "Debian $debianVersion", "XFCE desktop available", true),
    SystemEntry("U", "Ubuntu", "Planned", false),
    SystemEntry("A", "Arch Linux", "Planned", false),
    SystemEntry("F", "Fedora", "Planned", false),
)
