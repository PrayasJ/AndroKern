package dev.androkern.installer.look

import dev.androkern.installer.catalog.LookArea
import dev.androkern.installer.catalog.LookCatalog
import dev.androkern.installer.catalog.LookOption
import dev.androkern.installer.catalog.OptionRef

/**
 * The Look Studio engine as the UI sees it (docs/LOOK-STUDIO-SPEC.md section 4). Everything that changes something is blocking: call it from a
 * worker, follow progress through a [LookListener], stop with [cancel] from any thread. All operations are journaled and idempotent: a kill in
 * the middle is finished by calling the same thing again, and [recover] cleans what a dead process left.
 */
interface LookEngine {
    val catalog: LookCatalog

    // --- read (cheap, no guest access) ---------------------------------------------------------------------------------
    fun areas(): List<AreaView>
    fun selection(): LookSelection
    fun committed(): LookSelection
    fun status(): LookStatus
    /** The `chrome.v1` text for the current (preview) selection; send it with `DesktopHost.setChromeTheme`. */
    fun chromeThemeText(): String
    /** What selecting [option] would change and cost. Pure: nothing is installed or applied. */
    fun plan(area: String, option: String): Plan
    /** Size shown BEFORE selecting: the catalog numbers, or the exact `apt-get -s install` figures when the guest answers ([simulate]). */
    fun quote(area: String, option: String, simulate: Boolean = true): SizeQuote
    /** The light/dark of the phone, for `auto` and the chrome colours; call when it changes. Re-applies (and pushes the chrome) only when appearance is auto and the value changed. */
    fun setSystemDark(dark: Boolean, listener: LookListener = LookListener.NONE): SelectResult
    /** Environment for `DesktopSession.command` (`ANDROKERN_SCHEME` when appearance is auto, so the first start already has the right colours). */
    fun sessionEnv(): Map<String, String>

    // --- change (blocking; each returns after the live apply) ------------------------------------------------------------
    fun select(area: String, option: String, listener: LookListener = LookListener.NONE): SelectResult
    fun setAppearance(value: String, listener: LookListener = LookListener.NONE): SelectResult
    fun setAccent(hex: String?, listener: LookListener = LookListener.NONE): SelectResult
    fun setTouch(size: String, listener: LookListener = LookListener.NONE): SelectResult
    fun setSize(kind: SizeKind, value: Int?, listener: LookListener = LookListener.NONE): SelectResult
    /** Overrides one `chrome.v1` key (`null` = back to the preset). No guest and no install: only [LookListener.chrome] fires. */
    fun setChrome(key: String, value: String?, listener: LookListener = LookListener.NONE): SelectResult
    /** Stops the running operation at the next safe point (immediately for downloads). Partial downloads are deleted unless the failure was a retryable one. */
    fun cancel()

    // --- lifecycle -------------------------------------------------------------------------------------------------------
    /** Done: persists the selection (state and the guest's look.conf). Options only installed for previewing and not selected are removed unless in [keepForLater]. */
    fun commit(keepForLater: Set<OptionRef> = emptySet(), listener: LookListener = LookListener.NONE): CommitResult
    /** Leave without saving: the guest and the chrome go back to the committed look. Preview-only installs are removed unless in [keepForLater]. */
    fun revert(keepForLater: Set<OptionRef> = emptySet(), listener: LookListener = LookListener.NONE): CommitResult
    fun resetToDefault(listener: LookListener = LookListener.NONE): SelectResult
    /** Skip: commits the defaults (the AndroKern look); installs nothing beyond the add-on core. */
    fun skip(listener: LookListener = LookListener.NONE): CommitResult
    /** Reinstalls missing packages of options that are INSTALLED (never an unselected, uninstalled one), resyncs data, reapplies, cleans leftovers. */
    fun repair(listener: LookListener = LookListener.NONE)
    /** Options installed earlier and not selected now (for "Free N MB"), and options installed since the last commit only for previewing. */
    fun removable(): List<OptionView>
    fun previewedUnused(): List<OptionView>
    fun remove(options: List<OptionRef>, listener: LookListener = LookListener.NONE)
    /** Writes the shipped data files into the guest when they differ. Cheap; call at startup. Returns true if it wrote. */
    fun syncData(): Boolean
    /** Startup after a possible crash: finishes cleanup of open look operations (journal), reports what is still pending. */
    fun recover(): Recovery
    /** Deletes every leftover of fetching/installing (downloads, staging trees, apt archives we added, partials). Returns bytes freed. Also what the doctor's fix runs. */
    fun cleanLeftovers(): Long
    /** Size of such leftovers in bytes (for the doctor check `look-cache`). */
    fun leftoverBytes(): Long
}

enum class SizeKind { FONT, MONO, CURSOR }

/** What the user has chosen. [options] holds explicit choices; an area that is missing uses its catalog default. */
data class LookSelection(
    val options: Map<String, String> = emptyMap(),
    val accent: String? = null,
    val touch: String = "M",
    val fontSize: Int? = null,
    val monoSize: Int? = null,
    val cursorSize: Int? = null,
    val chrome: Map<String, String> = emptyMap(),
) {
    fun choice(cat: LookCatalog, area: String): String = options[area]?.takeIf { cat.option(area, it) != null } ?: cat.area(area)!!.default
    fun with(area: String, id: String) = copy(options = options + (area to id))
}

sealed interface LookStatus {
    /** Nothing was ever chosen (an install from before the Look Studio, or the step has not been reached). */
    data object NotConfigured : LookStatus
    data class Configuring(val preview: Boolean) : LookStatus
    data object Done : LookStatus
    data object Skipped : LookStatus
}

enum class InstallState { BUILTIN, INSTALLED, NOT_INSTALLED }

data class OptionView(
    val option: LookOption, val install: InstallState, val selected: Boolean, val committed: Boolean,
    /** Plain-language reason this option cannot be selected right now (a conflict), or null. */
    val blocked: String?,
    /** Installed during this studio session only for previewing (will be offered for removal). */
    val previewedOnly: Boolean,
) { val ref: OptionRef get() = option.ref }

data class AreaView(val area: LookArea, val options: List<OptionView>, val selectedId: String, val committedId: String, val locked: String?)

data class Plan(
    /** The selection that would result (includes `requires` and a forced appearance). */
    val result: LookSelection,
    val toInstall: List<LookOption>,
    val downloadMb: Int, val diskMb: Int,
    /** Changes beyond the clicked option, as sentences for the UI ("Dracula only has a dark variant: switching to dark"). */
    val sideEffects: List<String>,
    /** Non-null when the option cannot be selected; nothing would change. */
    val refused: String?,
)

data class SizeQuote(val downloadBytes: Long, val installBytes: Long, val exact: Boolean, val packages: List<String>, val alreadyInstalled: Boolean)

enum class LookStage(val title: String) {
    RESOLVING("Working out what to fetch"), DOWNLOADING("Downloading"), VERIFYING("Verifying"), UNPACKING("Unpacking"),
    INSTALLING("Installing"), APPLYING("Applying"), CLEANING("Cleaning up"), DONE("Done"),
}

/**
 * One progress sample, displayable as is: "Downloading papirus-icon-theme (2 of 3) 4.1 of 21.6 MB at 3.2 MB/s".
 * [bytesTotal] is 0 when unknown; [packages] are the package names being fetched or installed right now.
 */
data class LookProgress(
    val option: OptionRef?, val stage: LookStage, val detail: String,
    val bytesDone: Long = 0, val bytesTotal: Long = 0, val bytesPerSec: Long = 0,
    val itemIndex: Int = 0, val itemCount: Int = 0, val packages: List<String> = emptyList(),
)

enum class LookErrorKind { NO_NETWORK, NO_SPACE, CHECKSUM, CANCELLED, PACKAGE_MANAGER, GUEST, REFUSED, OTHER }

/** [retryable]: calling the same operation again can succeed (network, interrupted); the partial download is kept for it. */
data class LookError(val kind: LookErrorKind, val message: String, val retryable: Boolean)

interface LookListener {
    fun progress(p: LookProgress) {}
    fun line(text: String) {}
    /** Push this `chrome.v1` text to the compositor now. */
    fun chrome(text: String) {}
    companion object { val NONE: LookListener = object : LookListener {} }
}

enum class AppliedState { APPLIED_LIVE, SAVED_RESTART_NEEDED, NO_SESSION, FAILED }

data class SelectResult(
    val ok: Boolean, val applied: AppliedState,
    /** Tokens of what needs apps restarted: `libadwaita` (accent/palette), `gtk3-css` (touch sizes of installed skins). */
    val restartApps: List<String> = emptyList(),
    val message: String? = null, val error: LookError? = null,
    val chromeChanged: Boolean = false, val warnings: List<String> = emptyList(),
)

data class CommitResult(val ok: Boolean, val removed: List<OptionRef> = emptyList(), val kept: List<OptionRef> = emptyList(), val error: LookError? = null)

data class Recovery(val cleanedBytes: Long, val interruptedOps: List<String>, val pendingRetry: OptionRef?, val previewLeft: List<OptionRef>)
