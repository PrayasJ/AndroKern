package dev.androkern.app.setup.look

import dev.androkern.installer.catalog.LookCatalog
import java.util.Locale

/*
 * Look Studio: the types the compose UI needs, and the seam to the engine.
 *
 * The UI talks to a [LookBackend]. The real one is an adapter over LookController / LookEngine (docs/LOOK-STUDIO-SPEC.md section 4); it
 * is plugged in at [LookBackends.factory]. Tests and previews use [FakeLookBackend]. Option data (titles, ranks, sizes, swatches) comes
 * from the engine's own catalog, `Catalog.looks`, through [LookData]: the UI keeps no copy of it.
 */

/**
 * The areas of the engine (spec section 1) in tab order. [spec] is the engine's area id. Fonts is two engine areas (`font` and `mono`) on one tab.
 * [label] is what the tab says.
 */
enum class LookArea(val spec: String, val label: String, val blurb: String) {
    APPEARANCE("appearance", "Appearance", "Dark, light or automatic, and the accent colour."),
    WIDGETS("gtk", "Widgets", "Buttons, menus and controls in apps."),
    ICONS("icons", "Icons", "Icons of apps, files and folders. Icon sets are the big downloads."),
    CURSOR("cursor", "Cursor", "The mouse pointer."),
    FONTS("font", "Fonts", "Text in apps and windows."),
    MONO("mono", "Monospace", "Code and terminal text."),
    PANEL("panel", "Panel", "The bar or dock, and how big it is to touch."),
    WINDOWS("chrome", "Windows", "Title bars, buttons, corners and shadows."),
    WALLPAPER("wallpaper", "Wallpaper", "The picture behind your windows."),
    TERMINAL("terminal", "Terminal", "Colours of the terminal window."),
    APPS("apps", "Apps", "Browser and code editor.");

    /** False for Apps: it has no options of its own, it hosts the app picker. */
    val hasOptions: Boolean get() = this != APPS
    /** The tab this area is shown on (Monospace sits under Fonts). */
    val tab: LookArea get() = if (this == MONO) FONTS else this

    companion object {
        /** The tabs, in order. */
        val tabs: List<LookArea> = values().filter { it.tab == it }
        fun bySpec(spec: String): LookArea? = values().firstOrNull { it.spec == spec }
    }
}

/** The areas shown on [tab]. */
fun LookArea.areasOnTab(): List<LookArea> = if (this == LookArea.FONTS) listOf(LookArea.FONTS, LookArea.MONO) else listOf(this)

/** Touch size of the panel (the engine's `touch`). [px] is the panel height. */
enum class PanelSize(val label: String, val px: Int) { S("S", 48), M("M", 56), L("L", 64) }

/** What an option costs: [downloadMb] over the network, [diskMb] on the data partition when installed. */
data class Size(val downloadMb: Int, val diskMb: Int) {
    val isZero: Boolean get() = downloadMb == 0 && diskMb == 0
    operator fun plus(o: Size) = Size(downloadMb + o.downloadMb, diskMb + o.diskMb)
    companion object { val ZERO = Size(0, 0) }
}

/**
 * One choice in one area, from the engine catalog. [popular] is the top ranks (1 to 3). [live] false: applies only to apps started afterwards
 * (the area's mode is not `live`). [chromeLine] is the geometry line of window styles. [needsInstall]: not built in and has packages or a download.
 */
data class LookOption(
    val id: String, val area: LookArea, val name: String, val character: String, val swatch: List<Long>,
    val rank: Int, val popular: Boolean, val live: Boolean, val chromeLine: String?, val size: Size, val needsInstall: Boolean,
    val forcesAppearance: String?, val accentFixed: Boolean, val licence: String,
) {
    /** The engine's key of this option inside its area. */
    val key: String get() = id.substringAfter('.')
}

/** A shortcut that sets every area at once. [look] is the slug of the real render shown as its tile. A value may list alternatives with `|` (first one that exists wins). */
data class LookPreset(
    val id: String, val name: String, val tag: String, val look: String,
    val choices: Map<LookArea, String>, val accentHex: String = "#3DDC97", val touch: PanelSize = PanelSize.M,
    val textSize: Int = 11, val cursorSize: Int = 32,
)

/** One accent colour from the catalog. */
data class AccentChoice(val id: String, val name: String, val hex: String) {
    val argb: Long get() = 0xFF000000L or hex.removePrefix("#").toLong(16)
}

// ---------- fetching ----------

/** The stages the engine reports while an option is fetched (LookStage of the engine). */
enum class FetchStage(val label: String) {
    RESOLVING("Working out what to fetch"), DOWNLOADING("Downloading"), VERIFYING("Verifying"), UNPACKING("Unpacking"),
    INSTALLING("Installing"), APPLYING("Applying"), CLEANING("Cleaning up"), DONE("Done"),
}

/**
 * One progress sample as the engine gives it: stage, bytes (total 0 = unknown), speed, which package of how many, and the package names.
 * Everything the card and the preview header say comes from these fields through the functions below.
 */
data class FetchProgress(
    val stage: FetchStage = FetchStage.RESOLVING, val detail: String = "",
    val bytesDone: Long = 0, val bytesTotal: Long = 0, val bytesPerSec: Long = 0,
    val itemIndex: Int = 0, val itemCount: Int = 0, val packages: List<String> = emptyList(),
) {
    /** Known only while downloading with a known total; every other stage is shown as unknown work. */
    val fraction: Float? get() = if (stage == FetchStage.DOWNLOADING && bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else null
    val percent: Int? get() = fraction?.let { (it * 100).toInt() }

    /** "Downloading 3 of 7 'orchis-gtk-theme'", "Verifying", "Installing orchis-gtk-theme". */
    val stageLine: String get() = when (stage) {
        FetchStage.DOWNLOADING ->
            if (itemCount > 0 && packages.isNotEmpty()) "Downloading $itemIndex of $itemCount '${packages.first()}'"
            else if (itemCount > 1) "Downloading $itemIndex of $itemCount" else "Downloading"
        FetchStage.INSTALLING -> if (packages.isNotEmpty()) "Installing ${packages.first()}" + (if (packages.size > 1) " and ${packages.size - 1} more" else "") else "Installing"
        else -> stage.label
    }
    /** "4.1 of 21.6 MB" while the total is known, "4.1 MB" when not, null before any byte. */
    val bytesLine: String? get() = when {
        stage != FetchStage.DOWNLOADING || bytesDone <= 0 -> null
        bytesTotal > 0 -> "${mb(bytesDone)} of ${mb(bytesTotal)} MB"
        else -> "${mb(bytesDone)} MB"
    }
    val speedLine: String? get() = if (stage == FetchStage.DOWNLOADING && bytesPerSec > 0) "${mb(bytesPerSec)} MB/s" else null
    /** The two lines joined for a narrow place: "4.1 of 21.6 MB at 3.2 MB/s". */
    val transferLine: String? get() = bytesLine?.let { b -> speedLine?.let { "$b at $it" } ?: b }
}

private fun mb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / 1_000_000.0)

enum class FetchErrorKind { NO_NETWORK, NO_SPACE, CHECKSUM, CANCELLED, OTHER }

/** A failed fetch in the engine's terms. [needMb] and [freeMb] are set for NO_SPACE when the engine knows them. */
data class FetchError(val kind: FetchErrorKind, val message: String = "", val retryable: Boolean = true, val needMb: Int? = null, val freeMb: Int? = null) {
    /** Plain-language text for the card. */
    val text: String get() = when (kind) {
        FetchErrorKind.NO_NETWORK -> "No network. Check your connection, then retry."
        FetchErrorKind.NO_SPACE -> if (needMb != null && freeMb != null) "Not enough space: needs $needMb MB, $freeMb MB free." else "Not enough space. ${message}".trim()
        FetchErrorKind.CHECKSUM -> "The download did not match its checksum and was thrown away. Retry fetches it again."
        FetchErrorKind.CANCELLED -> "Cancelled."
        FetchErrorKind.OTHER -> message.ifBlank { "That did not work." }
    }
}

/** Where an option's install stands. */
sealed interface OptionInstall {
    /** Nothing to download, or already downloaded. */
    data object Ready : OptionInstall
    /** Needs [size] that is not on the device and nothing is happening. */
    data class Needs(val size: Size) : OptionInstall
    /** Fetching and installing; [progress] is the latest sample. */
    data class Installing(val progress: FetchProgress = FetchProgress()) : OptionInstall
    /** The fetch failed; Retry is offered when [FetchError.retryable]. */
    data class Failed(val error: FetchError) : OptionInstall
    /** Not enough free space, found before starting: [needMb] required, [freeMb] free. */
    data class NoSpace(val needMb: Int, val freeMb: Int) : OptionInstall
}

/** What the preview area shows. */
sealed interface PreviewState {
    /** The desktop session is not running: a "Start preview" button with the still of the current look behind it. */
    data object NotStarted : PreviewState
    /** Starting the session (spinner over the still). */
    data object Starting : PreviewState
    /** The real desktop is on the surface. */
    data object Live : PreviewState
    /** The session failed: the compositor's chrome scene (Windows) or the static real render, with [message] and Try again. */
    data class Unavailable(val message: String) : PreviewState
}

/** A change the rules made on top of what the user chose, shown once as a quiet note. */
data class Adjustment(val area: LookArea, val from: String, val to: String, val reason: String)

/** An option installed during this studio session only for looking at it, offered for removal when the user finishes. */
data class PreviewedOption(val optionId: String, val name: String, val diskMb: Int)

/** The engine reports back through these (from any thread; the model hops to its own state). */
interface LookBackendListener {
    fun onInstallState(optionId: String, state: OptionInstall)
    /** The engine deleted the download cache of [optionId] after applying it: [freedMb] MB (the engine's cleanup result). */
    fun onCleaned(optionId: String, freedMb: Int) {}
    /** A result says apps must be restarted to show a change (the engine's restart tokens: `libadwaita`, `gtk3-css`). */
    fun onRestartNeeded(tokens: List<String>) {}
}

/**
 * What the studio asks of the engine. Calls return at once; progress, failures and cleanup come back through [listener].
 * [applyArea] applies live to the running desktop (the option is on the device when it is called).
 */
interface LookBackend {
    var listener: LookBackendListener?
    /** The engine's own catalog: areas, options, accents. */
    val catalog: LookCatalog
    /** Free space on the data partition, in MB. */
    fun freeMb(): Int
    /** UI option ids (`gtk.orchis`) installed on the device now; built-in options need not be listed. */
    fun installedOptions(): Set<String>
    /** The saved or in-progress choices (empty when none were made yet). */
    fun savedChoices(): Map<LookArea, String>
    fun savedAccent(): String? = null
    fun savedTouch(): PanelSize? = null
    fun savedTextSize(): Int? = null
    fun savedCursorSize(): Int? = null
    /** The exact size of an option when the guest can say (the engine's `quote`), else null and the catalog numbers are used. */
    fun quote(optionId: String): Size? = null
    /** True once the user skipped or committed: the setup step is not offered again. */
    fun decided(): Boolean
    fun install(optionId: String)
    fun cancelInstall(optionId: String)
    fun applyArea(area: LookArea, optionId: String)
    fun applyAccent(hex: String)
    fun applyTouch(size: PanelSize)
    fun applyTextSize(pt: Int)
    fun applyCursorSize(px: Int)
    /** The scheme the phone is in now (`auto` follows it). */
    fun setSystemDark(dark: Boolean) {}
    fun restartApps()
    /** Starts the desktop session for the preview. */
    fun startPreview()
    /** Skip: commits the defaults; options installed for previewing are removed. */
    fun skip()
    /** Done: commits; previewed options not selected are removed unless in [keepForLater]. */
    fun commit(keepForLater: Set<String>)
    /** The studio is closing: the chrome demo scene goes off and the committed look's title bars stay for the real session. */
    fun leavePreview() {}
}

/** The one place where the real backend is plugged in; null until the engine adapter exists (entry points stay hidden). */
object LookBackends {
    @Volatile var factory: ((context: android.content.Context, layout: dev.androkern.installer.Layout) -> LookBackend)? = null
    val available: Boolean get() = factory != null
    /** Reads whether the user already skipped or committed (from the saved state, without building a backend); null = never auto-offer. */
    @Volatile var decidedProbe: ((layout: dev.androkern.installer.Layout) -> Boolean)? = null
    /** The setup step is due: a backend exists and the user has not decided yet. */
    fun offerDue(layout: dev.androkern.installer.Layout): Boolean = factory != null && decidedProbe?.invoke(layout) == false
}

/**
 * An in-memory backend for previews and tests. Installs advance only when the test calls [progress], [finish], [fail] or [clean], so
 * every state can be reached deterministically.
 */
class FakeLookBackend(
    override val catalog: LookCatalog, var free: Int = 4000, installed: Set<String> = emptySet(),
    var saved: Map<LookArea, String> = emptyMap(), var isDecided: Boolean = false,
) : LookBackend {
    override var listener: LookBackendListener? = null
    private val on = installed.toMutableSet()
    val log = mutableListOf<String>()
    val installing = linkedSetOf<String>()
    var previewStarts = 0
    var restarts = 0
    var skipped = false
    var committed = false
    var keptOnCommit: Set<String> = emptySet()
    var quotes: Map<String, Size> = emptyMap()

    override fun freeMb() = free
    override fun installedOptions(): Set<String> = on.toSet()
    override fun savedChoices() = saved
    override fun quote(optionId: String) = quotes[optionId]
    override fun decided() = isDecided
    override fun install(optionId: String) { log += "install:$optionId"; installing += optionId; listener?.onInstallState(optionId, OptionInstall.Installing()) }
    override fun cancelInstall(optionId: String) { log += "cancel:$optionId"; installing -= optionId }
    override fun applyArea(area: LookArea, optionId: String) { log += "apply:${area.name}=$optionId" }
    override fun applyAccent(hex: String) { log += "accent:$hex" }
    override fun applyTouch(size: PanelSize) { log += "touch:${size.name}" }
    override fun applyTextSize(pt: Int) { log += "text:$pt" }
    override fun applyCursorSize(px: Int) { log += "cursor:$px" }
    override fun setSystemDark(dark: Boolean) { log += "dark:$dark" }
    override fun restartApps() { log += "restart"; restarts++ }
    override fun startPreview() { log += "preview"; previewStarts++ }
    override fun skip() { log += "skip"; skipped = true; isDecided = true }
    override fun commit(keepForLater: Set<String>) { log += "commit"; committed = true; isDecided = true; keptOnCommit = keepForLater }

    fun progress(optionId: String, p: FetchProgress) { listener?.onInstallState(optionId, OptionInstall.Installing(p)) }
    fun finish(optionId: String) { installing -= optionId; on += optionId; listener?.onInstallState(optionId, OptionInstall.Ready) }
    fun fail(optionId: String, error: FetchError = FetchError(FetchErrorKind.NO_NETWORK)) { installing -= optionId; listener?.onInstallState(optionId, OptionInstall.Failed(error)) }
    fun clean(optionId: String, freedMb: Int) { listener?.onCleaned(optionId, freedMb) }
    fun needsRestart(vararg tokens: String) { listener?.onRestartNeeded(tokens.toList()) }
    var left = 0
    override fun leavePreview() { left++ }
}

/** The engine catalog as the app ships it (assets `catalog/looks/...`), for previews and the debug gallery. */
fun lookCatalogFromAssets(context: android.content.Context): LookCatalog = LookCatalog.parse { context.assets.open("catalog/$it").bufferedReader().readText() }
