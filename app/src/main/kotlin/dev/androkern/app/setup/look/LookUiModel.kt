package dev.androkern.app.setup.look

/*
 * Look Studio: the types the compose UI needs, and the seam to the engine.
 *
 * The UI never talks to the engine (installer/ LookEngine, app LookController) directly: it talks to a [LookBackend]. Until the
 * engine's API (docs/LOOK-STUDIO-SPEC.md) is final, [LookBackends.factory] stays null (the entry points are then hidden), tests
 * and previews use [FakeLookBackend], and the owner of LookController plugs an adapter in at one place.
 */

/** The ten areas, in tab order. [spec] is the engine's area id (docs/LOOK-STUDIO-SPEC.md section 1); Fonts is `font` here and also drives `mono`.  [restartNote] is the default for options of that area that only apply to newly started apps. */
enum class LookArea(val spec: String, val label: String, val blurb: String, val restartNote: Boolean = false) {
    APPEARANCE("appearance", "Appearance", "Dark, light or automatic, and the accent colour."),
    WIDGETS("gtk", "Widgets", "Buttons, menus and controls in apps."),
    ICONS("icons", "Icons", "Icons of apps, files and folders."),
    CURSOR("cursor", "Cursor", "The mouse pointer.", restartNote = true),
    FONTS("font", "Fonts", "Text in apps and windows.", restartNote = true),
    PANEL("panel", "Panel", "The bar or dock, and how big it is to touch."),
    WINDOWS("chrome", "Windows", "Title bars, buttons, corners and shadows."),
    WALLPAPER("wallpaper", "Wallpaper", "The picture behind your windows."),
    TERMINAL("terminal", "Terminal", "Colours of the terminal window.", restartNote = true),
    APPS("apps", "Apps", "Browser and code editor.");

    /** False for Apps: it has no options of its own, it hosts the app picker. */
    val hasOptions: Boolean get() = this != APPS
}

/** Touch size of the panel. [px] is the panel height the engine receives. */
enum class PanelSize(val label: String, val px: Int) { S("S", 48), M("M", 56), L("L", 64) }

/** A named download (a Debian package group or a pinned archive). [mb] is what it adds to the disk. */
data class Pack(val id: String, val name: String, val mb: Int)

/**
 * One choice in one area. [swatch] is 3 to 5 ARGB colours (what the card shows); [packs] are the downloads it needs (empty =
 * nothing to install); [live] false means it applies only to apps started afterwards; [chrome] is the extra detail line of the
 * Windows area (title bar buttons, corner radius).
 */
data class LookOption(
    val id: String, val area: LookArea, val name: String, val character: String, val swatch: List<Long>,
    val packs: List<String> = emptyList(), val popular: Boolean = false, val live: Boolean = true, val chrome: String? = null,
)

/** A shortcut that sets every area at once. [look] is the slug of the real render (docs/themes/screens) shown as its tile. */
data class LookPreset(
    val id: String, val name: String, val tag: String, val look: String,
    val choices: Map<LookArea, String>, val accent: String = "green", val panelSize: PanelSize = PanelSize.M,
)

/** One accent colour of the Appearance area. */
data class Accent(val id: String, val name: String, val argb: Long)

/** Where an option's install stands. */
sealed interface OptionInstall {
    /** Nothing to download, or already downloaded. */
    data object Ready : OptionInstall
    /** Needs [mb] MB that are not on the device yet and nothing is happening. */
    data class Needs(val mb: Int) : OptionInstall
    /** Downloading and installing; [fraction] is null while unknown. */
    data class Installing(val fraction: Float?) : OptionInstall
    /** The download or install failed; [message] is plain language. Retry is offered. */
    data class Failed(val message: String) : OptionInstall
    /** Not enough free space: [needMb] required, [freeMb] free. */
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
    /** The session failed: the static real render of the nearest look, with [message] and Try again. */
    data class Unavailable(val message: String) : PreviewState
}

/** A change the rules made on top of what the user chose, shown once as a quiet note ("Widgets changed to AndroKern: Nord is dark only."). */
data class Adjustment(val area: LookArea, val from: String, val to: String, val reason: String)

/** Why a size-and-state callback happened; the engine reports back through these. */
interface LookBackendListener {
    fun onInstallState(optionId: String, state: OptionInstall)
}

/**
 * What the studio asks of the engine. All calls return at once; progress and failures come back through [listener].
 * [applyArea] applies live to the running desktop session (the option is already installed when it is called).
 */
interface LookBackend {
    var listener: LookBackendListener?
    /** Free space on the data partition, in MB. */
    fun freeMb(): Int
    /** Option ids whose packs are on the device now (the base add-on's own fonts and icons are included). */
    fun installedPacks(): Set<String>
    /** The saved choices (or empty when none were made yet). */
    fun savedChoices(): Map<LookArea, String>
    fun savedAccent(): String? = null
    fun savedPanelSize(): PanelSize? = null
    /** True once the user skipped or committed: the setup step is not offered again. */
    fun decided(): Boolean
    fun install(optionId: String)
    fun cancelInstall(optionId: String)
    fun applyArea(area: LookArea, optionId: String)
    fun applyAccent(accentId: String)
    fun applyPanelSize(size: PanelSize)
    /** Restarts the apps that only pick up cursor, font and terminal changes when they start. */
    fun restartApps()
    /** Starts the desktop session for the preview. */
    fun startPreview()
    fun skip()
    fun commit()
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
 * An in-memory backend for previews and tests. Installs finish only when the test calls [finish], [fail] or [progress], so
 * every state can be reached deterministically.
 */
class FakeLookBackend(
    var free: Int = 4000, installed: Set<String> = LookCatalog.BASE_PACKS,
    var saved: Map<LookArea, String> = emptyMap(), var isDecided: Boolean = false,
) : LookBackend {
    override var listener: LookBackendListener? = null
    private val packs = installed.toMutableSet()
    val log = mutableListOf<String>()
    val installing = linkedSetOf<String>()
    var previewStarts = 0
    var restarts = 0
    var skipped = false
    var committed = false

    override fun freeMb() = free
    override fun installedPacks(): Set<String> = packs.toSet()
    override fun savedChoices() = saved
    override fun decided() = isDecided
    override fun install(optionId: String) { log += "install:$optionId"; installing += optionId; listener?.onInstallState(optionId, OptionInstall.Installing(null)) }
    override fun cancelInstall(optionId: String) { log += "cancel:$optionId"; installing -= optionId }
    override fun applyArea(area: LookArea, optionId: String) { log += "apply:${area.name}=$optionId" }
    override fun applyAccent(accentId: String) { log += "accent:$accentId" }
    override fun applyPanelSize(size: PanelSize) { log += "panel:${size.name}" }
    override fun restartApps() { log += "restart"; restarts++ }
    override fun startPreview() { log += "preview"; previewStarts++ }
    override fun skip() { log += "skip"; skipped = true; isDecided = true }
    override fun commit() { log += "commit"; committed = true; isDecided = true }

    fun progress(optionId: String, fraction: Float) { listener?.onInstallState(optionId, OptionInstall.Installing(fraction)) }
    fun finish(optionId: String) {
        installing -= optionId
        LookCatalog.option(optionId)?.packs?.let { packs += it }
        listener?.onInstallState(optionId, OptionInstall.Ready)
    }
    fun fail(optionId: String, message: String = "The download did not finish.") { installing -= optionId; listener?.onInstallState(optionId, OptionInstall.Failed(message)) }
}
