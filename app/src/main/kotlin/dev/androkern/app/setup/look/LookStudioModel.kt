package dev.androkern.app.setup.look

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.setup.look.LookArea.*

/** Free space kept back after an install, in MB (the engine's preflight: 200 MB plus the option's disk size). */
const val LOOK_SPACE_MARGIN_MB = 200

/** Phone (stacked) or tablet/landscape (side by side). */
enum class LookLayoutKind { Stacked, SideBySide }

object LookLayout {
    /** Side by side from 840 dp wide (the setup flow's wide threshold), or when the window is landscape and at least 600 dp wide. */
    fun kind(widthDp: Int, heightDp: Int): LookLayoutKind =
        if (widthDp >= 840 || (widthDp >= 600 && widthDp > heightDp)) LookLayoutKind.SideBySide else LookLayoutKind.Stacked

    /** Phone preview height: about 40 % of the window. */
    fun previewHeightDp(heightDp: Int): Int = (heightDp * 0.4f).toInt().coerceIn(160, 360)
}

/** Maps the real desktop session to what the preview shows. [available] is false on a build without the compositor library. */
fun previewStateFor(session: DesktopState, available: Boolean, startRequested: Boolean): PreviewState = when {
    !available -> PreviewState.Unavailable("The live desktop is not in this build.")
    session is DesktopState.Running -> PreviewState.Live
    session is DesktopState.Starting -> PreviewState.Starting
    session is DesktopState.Failed -> PreviewState.Unavailable(session.message)
    startRequested -> PreviewState.Starting
    else -> PreviewState.NotStarted
}

/**
 * What the preview draws for a state and an area (pure, so the rule is tested): the compositor's chrome scene when the Windows tab is
 * open and no guest session shows (not started, or failed), the live session otherwise, the still of a real render as the last resort.
 */
enum class PreviewSurface { Live, ChromeScene, Still }

fun surfaceFor(state: PreviewState, windowsTab: Boolean, compositorAvailable: Boolean): PreviewSurface = when {
    state == PreviewState.Live -> PreviewSurface.Live
    state is PreviewState.Starting -> PreviewSurface.Still
    compositorAvailable && (windowsTab || state is PreviewState.Unavailable) && state != PreviewState.Starting -> PreviewSurface.ChromeScene
    else -> PreviewSurface.Still
}

/** The still (real render of the nearest look) for the current choices: the preset that matches most areas wins; ties go to widgets. */
fun stillFor(data: LookData, choices: Map<LookArea, String>): String {
    var best = data.presets.first()
    var bestScore = -1
    for (p in data.presets) {
        val r = data.resolve(p)
        val score = r.count { (a, id) -> choices[a] == id } * 2 + (if (r[WIDGETS] == choices[WIDGETS]) 1 else 0) + (if (r[PANEL] == choices[PANEL]) 1 else 0)
        if (score > bestScore) { best = p; bestScore = score }
    }
    return best.look
}

/**
 * The state of the studio and every rule that changes it. Pure apart from compose state holders and the [backend] calls, so it is unit-tested on
 * the host.
 *
 * Flow: [select] applies live when the option is on the device, otherwise checks space and asks the engine to fetch it; the choice is applied
 * when the engine reports Ready. Progress (stage, bytes, speed), failures and cleanup arrive through [LookBackendListener]. [previous] is the
 * state before the latest change, shown while [peeking]. [skip] and [done] end the step; [done] first offers the previewed-but-unused options.
 */
class LookStudioModel(private val backend: LookBackend, val data: LookData = LookData(backend.catalog)) : LookBackendListener {
    var choices by mutableStateOf(data.defaults); private set
    var accent by mutableStateOf(data.defaultAccent); private set
    var touch by mutableStateOf(PanelSize.M); private set
    var textSize by mutableStateOf(11); private set
    var cursorSize by mutableStateOf(32); private set
    var installs by mutableStateOf<Map<String, OptionInstall>>(emptyMap()); private set
    /** Choices waiting for their download, per area. */
    var pending by mutableStateOf<Map<LookArea, String>>(emptyMap()); private set
    var previous by mutableStateOf<Map<LookArea, String>?>(null); private set
    var peeking by mutableStateOf(false); private set
    var notes by mutableStateOf<List<Adjustment>>(emptyList()); private set
    var restartNeeded by mutableStateOf(false); private set
    var finished by mutableStateOf(false); private set
    var skipped by mutableStateOf(false); private set
    var freeMb by mutableStateOf(backend.freeMb()); private set
    /** Light or dark phone: `auto` and the chrome colours follow it. Set by the host. */
    var systemDark by mutableStateOf(true); private set
    /** MB the engine reported freeing after applying each option ("Cleaned up 22 MB"). */
    var cleaned by mutableStateOf<Map<String, Int>>(emptyMap()); private set
    /** Options fetched during this session (candidates for the Done review). */
    var fetchedHere by mutableStateOf<Set<String>>(emptySet()); private set
    var reviewing by mutableStateOf(false); private set
    var keep by mutableStateOf<Set<String>>(emptySet()); private set
    private var installedOptions by mutableStateOf(backend.installedOptions())
    private var restartAreas = emptySet<LookArea>()
    /** The engine's restart tokens of the last results (`libadwaita`, `gtk3-css`). */
    var restartTokens by mutableStateOf<Set<String>>(emptySet()); private set

    init {
        backend.listener = this
        val saved = backend.savedChoices()
        if (saved.isNotEmpty()) choices = data.defaults + saved.filterValues { data.option(it) != null }
        backend.savedAccent()?.let { accent = it }
        backend.savedTouch()?.let { touch = it }
        backend.savedTextSize()?.let { textSize = it }
        backend.savedCursorSize()?.let { cursorSize = it }
    }

    /** What the preview shows right now: the previous choices while holding, the current ones otherwise. */
    val shown: Map<LookArea, String> get() = if (peeking) previous ?: choices else choices

    fun choice(area: LookArea): String? = choices[area]
    fun isSelected(optionId: String): Boolean = data.option(optionId)?.let { choices[it.area] == optionId } == true
    fun isPending(optionId: String): Boolean = data.option(optionId)?.let { pending[it.area] == optionId } == true

    /** The chrome.v1 text for what is shown (the Windows preview and the compositor chrome scene). */
    fun chromeText(): String = data.chromeText(shown, accent, touch, textSize, cursorSize, systemDark)
    fun stillSlug(): String = stillFor(data, shown)

    // ---------- sizes ----------

    fun isInstalled(optionId: String): Boolean = data.option(optionId)?.let { !it.needsInstall || optionId in installedOptions } ?: false

    /** What fetching [optionId] adds (the engine's exact quote when it has one); zero once it is on the device. */
    fun sizeOf(optionId: String): Size {
        val o = data.option(optionId) ?: return Size.ZERO
        if (isInstalled(optionId)) return Size.ZERO
        return backend.quote(optionId) ?: o.size
    }

    /** The line on a card BEFORE choosing: "Built in", "Already installed" or "+12 MB download, 38 MB on disk". */
    fun sizeLine(optionId: String): String {
        val o = data.option(optionId) ?: return ""
        return when {
            !o.needsInstall -> "Built in"
            isInstalled(optionId) -> "Already installed"
            else -> sizeText(sizeOf(optionId))
        }
    }

    /** Options whose fetch the current and waiting choices need, each once. */
    fun neededOptions(): List<String> = (choices + pending).values.distinct().filter { data.option(it) != null && !isInstalled(it) }

    /** Added by the choices: the sum of every option still to fetch (an upper bound: packages two options share count twice). */
    fun totalAdded(): Size = neededOptions().fold(Size.ZERO) { acc, id -> acc + sizeOf(id) }

    /** "Added by your choices: +12 MB download, 38 MB on disk"; null when nothing is to fetch. */
    fun totalLine(): String? = totalAdded().takeIf { !it.isZero }?.let { "Added by your choices: ${sizeText(it)}" }

    /** Install state of one option as the card shows it. */
    fun installOf(optionId: String): OptionInstall {
        installs[optionId]?.let { if (it !is OptionInstall.Ready) return it }
        return if (isInstalled(optionId)) OptionInstall.Ready else OptionInstall.Needs(sizeOf(optionId))
    }

    /** The sample of the fetch that runs now (for the preview header), with its option. */
    fun activeFetch(): Pair<LookOption, FetchProgress>? =
        installs.entries.firstNotNullOfOrNull { (id, s) -> (s as? OptionInstall.Installing)?.let { id to it.progress } }?.let { (id, p) -> data.option(id)?.let { it to p } }

    /** "Cleaned up 22 MB" for an option the engine cleaned after applying it, else null. */
    fun cleanedLine(optionId: String): String? = cleaned[optionId]?.takeIf { it > 0 }?.let { "Cleaned up $it MB" }
    val cleanedTotalMb: Int get() = cleaned.values.sum()

    // ---------- rules ----------

    val accentEnabled: Boolean get() = data.accentEnabled(choices[WIDGETS])

    /** Why [optionId] is marked, or null. Only Appearance values a fixed-palette widget theme cannot show are. */
    fun disabledReason(optionId: String): String? {
        val o = data.option(optionId) ?: return null
        val forced = data.forcedAppearance(choices[WIDGETS]) ?: return null
        if (o.area == APPEARANCE && o.key != forced) return "Choosing this switches Widgets to ${data.option(data.defaults[WIDGETS] ?: "")?.name ?: "the default"}."
        return null
    }

    fun hint(area: LookArea): String? = choices[area]?.let { data.hint(area, it, choices) }

    // ---------- actions ----------

    /** Selects [optionId]. Returns false when nothing changed (already chosen, unknown, or no space). */
    fun select(optionId: String): Boolean {
        val o = data.option(optionId) ?: return false
        if (peeking) endPeek()
        if (choices[o.area] == optionId && pending[o.area] == null) return false
        if (choices[o.area] == optionId) { cancelPending(o.area); return true }
        if (pending[o.area] == optionId && installs[optionId] is OptionInstall.Installing) return false
        notes = emptyList()
        refresh()
        cancelPending(o.area)
        if (isInstalled(optionId)) { change { setChoice(o.area, optionId) }; return true }
        val need = needWith(o.area, optionId) + LOOK_SPACE_MARGIN_MB
        if (freeMb < need) {
            installs = installs + (optionId to OptionInstall.NoSpace(need, freeMb)); return false
        }
        pending = pending + (o.area to optionId)
        installs = installs + (optionId to OptionInstall.Installing())
        backend.install(optionId)
        return true
    }

    /** Disk MB needed for [optionId] together with the other areas' waiting fetches. */
    private fun needWith(area: LookArea, optionId: String, others: Map<LookArea, String> = pending): Int =
        (others.filterKeys { it != area }.values + optionId).distinct().filter { !isInstalled(it) }.sumOf { sizeOf(it).diskMb }

    /** Drops the waiting fetch of [area] (the user picked something else), stopping it unless another area needs the same option. */
    private fun cancelPending(area: LookArea) {
        val id = pending[area] ?: return
        pending = pending - area
        if (installs[id] is OptionInstall.Installing && id !in pending.values) { backend.cancelInstall(id); installs = installs - id }
    }

    /** Retries a failed fetch (or a "no space" after the user freed some). */
    fun retry(optionId: String) {
        if (data.option(optionId) == null) return
        installs = installs - optionId
        select(optionId)
    }

    fun cancel(optionId: String) {
        val o = data.option(optionId) ?: return
        if (installs[optionId] !is OptionInstall.Installing) return
        backend.cancelInstall(optionId)
        installs = installs - optionId
        if (pending[o.area] == optionId) pending = pending - o.area
    }

    /** Applies a preset: every area at once, counted as one change for Compare. Fetches for missing options start together. */
    fun applyPreset(id: String) {
        val p = data.preset(id) ?: return
        if (peeking) endPeek()
        notes = emptyList(); refresh()
        val before = choices
        val next = data.defaults + data.resolve(p)
        var applied = choices
        val newPending = pending.toMutableMap()
        for ((area, optionId) in next) {
            if (applied[area] == optionId) { newPending.remove(area)?.let { gone -> if (gone !in newPending.values && installs[gone] is OptionInstall.Installing) { backend.cancelInstall(gone); installs = installs - gone } }; continue }
            if (isInstalled(optionId)) { applied = applied + (area to optionId); newPending.remove(area); continue }
            startOrBlock(area, optionId, newPending)
        }
        pending = newPending
        if (applied != before) { previous = before; choices = applied; for ((a, o) in applied) if (before[a] != o) { backend.applyArea(a, o); markRestart(o) } }
        if (accent != p.accentHex) { accent = p.accentHex; backend.applyAccent(accent) }
        if (touch != p.touch) { touch = p.touch; backend.applyTouch(touch) }
        if (textSize != p.textSize) { textSize = p.textSize; backend.applyTextSize(textSize) }
        if (cursorSize != p.cursorSize) { cursorSize = p.cursorSize; backend.applyCursorSize(cursorSize) }
    }

    private fun startOrBlock(area: LookArea, optionId: String, into: MutableMap<LookArea, String>) {
        val need = needWith(area, optionId, into) + LOOK_SPACE_MARGIN_MB
        if (freeMb < need) { installs = installs + (optionId to OptionInstall.NoSpace(need, freeMb)); return }
        into[area] = optionId
        if (installs[optionId] !is OptionInstall.Installing) { installs = installs + (optionId to OptionInstall.Installing()); backend.install(optionId) }
    }

    fun chooseAccent(hex: String) {
        if (!accentEnabled || accent.equals(hex, true) || data.accents.none { it.hex.equals(hex, true) }) return
        accent = hex.uppercase(); backend.applyAccent(accent)
    }

    fun chooseTouch(size: PanelSize) { if (touch != size) { touch = size; backend.applyTouch(size) } }
    fun chooseTextSize(pt: Int) { if (textSize != pt) { textSize = pt; backend.applyTextSize(pt) } }
    fun chooseCursorSize(px: Int) { if (cursorSize != px) { cursorSize = px; backend.applyCursorSize(px) } }

    /** Back to the defaults (the AndroKern look): built in, so it is instant. */
    fun reset() {
        for (id in pending.values.distinct()) if (installs[id] is OptionInstall.Installing) backend.cancelInstall(id)
        pending = emptyMap(); installs = installs.filterValues { it is OptionInstall.Ready }; notes = emptyList(); reviewing = false
        val before = choices
        if (peeking) endPeek()
        if (before != data.defaults) {
            previous = before; choices = data.defaults
            for ((a, o) in data.defaults) if (before[a] != o) { backend.applyArea(a, o); markRestart(o) }
        }
        if (accent != data.defaultAccent) { accent = data.defaultAccent; backend.applyAccent(accent) }
        if (touch != PanelSize.M) { touch = PanelSize.M; backend.applyTouch(touch) }
        if (textSize != 11) { textSize = 11; backend.applyTextSize(11) }
        if (cursorSize != 32) { cursorSize = 32; backend.applyCursorSize(32) }
    }

    /** Hold-to-peek: shows the state before the latest change on the real desktop; release restores. No-op with nothing to compare. */
    fun startPeek(): Boolean {
        val prev = previous ?: return false
        if (peeking) return true
        peeking = true
        for ((a, o) in prev) if (choices[a] != o) backend.applyArea(a, o)
        return true
    }

    fun endPeek() {
        if (!peeking) return
        val prev = previous
        peeking = false
        if (prev != null) for ((a, o) in choices) if (prev[a] != o) backend.applyArea(a, o)
    }

    /** Skip: ends the step with the defaults, never asks. */
    fun skip() { if (peeking) endPeek(); cancelAllPending(); backend.skip(); skipped = true; finished = true }

    // ---------- done and the review ----------

    /** Options fetched in this session that are not part of the choices: the engine removes them unless kept. */
    fun previewedUnused(): List<PreviewedOption> {
        val used = choices.values.toSet()
        return fetchedHere.filter { it !in used }.mapNotNull { id -> data.option(id)?.let { PreviewedOption(id, it.name, it.size.diskMb) } }.sortedBy { it.name }
    }

    /** MB freed when the review ends as it stands (unkept options), and MB kept. */
    fun freedMb(): Int = previewedUnused().filter { it.optionId !in keep }.sumOf { it.diskMb }
    fun keptMb(): Int = previewedUnused().filter { it.optionId in keep }.sumOf { it.diskMb }

    fun toggleKeep(optionId: String) { keep = if (optionId in keep) keep - optionId else keep + optionId }

    /**
     * Done. Waiting fetches are cancelled (the earlier choice stays). When options were fetched only to look at them, the review opens first
     * (returns false); otherwise it commits at once (returns true).
     */
    fun done(): Boolean {
        if (peeking) endPeek()
        cancelAllPending()
        if (previewedUnused().isNotEmpty() && !reviewing) { reviewing = true; return false }
        return confirmDone()
    }

    /** Leaves the review without finishing (back to the options). */
    fun backFromReview() { reviewing = false }

    /** Commits with the keep-for-later toggles as they are. Default of every toggle: off, so the options are removed. */
    fun confirmDone(): Boolean {
        backend.commit(keep.filter { k -> previewedUnused().any { it.optionId == k } }.toSet())
        reviewing = false; finished = true
        return true
    }

    private fun cancelAllPending() {
        for (id in pending.values.distinct()) if (installs[id] is OptionInstall.Installing) backend.cancelInstall(id)
        for (id in installs.keys.toList()) if (installs[id] is OptionInstall.Installing) installs = installs - id
        pending = emptyMap()
    }

    fun restartApps() { if (restartNeeded) { backend.restartApps(); restartNeeded = false; restartAreas = emptySet(); restartTokens = emptySet() } }

    /** What the restart banner lists: areas that reach only new apps, then the engine's tokens in words. */
    fun restartReasons(): List<String> = restartAreas.map { it.label.lowercase() } + restartTokens.map { LookAdapterModel.restartLabel(it) }
    val restartAreasNow: Set<LookArea> get() = restartAreas

    /** True once the user changed anything on [tab] from the defaults. */
    fun customised(tab: LookArea): Boolean = when (tab) {
        APPS -> false // the app choice belongs to the desktop add-on, it is not part of the look
        APPEARANCE -> differs(APPEARANCE) || !accent.equals(data.defaultAccent, true)
        PANEL -> differs(PANEL) || touch != PanelSize.M
        FONTS -> differs(FONTS) || differs(MONO) || textSize != 11
        CURSOR -> differs(CURSOR) || cursorSize != 32
        else -> differs(tab)
    }
    private fun differs(a: LookArea) = choices[a] != data.defaults[a]
    val customisedCount: Int get() = LookArea.tabs.count { customised(it) }
    val busy: Boolean get() = pending.isNotEmpty()

    /** Re-reads free space and installed options (before a decision that depends on them). */
    fun refresh() { freeMb = backend.freeMb(); installedOptions = backend.installedOptions() }

    fun startPreview() = backend.startPreview()

    /** The app is dark or light now: `auto` and the chrome colours follow it, and the engine is told. */
    fun updateSystemDark(dark: Boolean) { if (systemDark != dark) { systemDark = dark; backend.setSystemDark(dark) } }

    // ---------- engine callbacks ----------

    override fun onInstallState(optionId: String, state: OptionInstall) {
        val o = data.option(optionId) ?: return
        if (state is OptionInstall.Ready) {
            val wasFetching = installs[optionId] is OptionInstall.Installing
            refresh()
            installs = installs - optionId
            if (wasFetching || pending[o.area] == optionId) fetchedHere = fetchedHere + optionId
            if (pending[o.area] == optionId) { pending = pending - o.area; change { setChoice(o.area, optionId) } }
            return
        }
        // A cancelled fetch is not an error: back to "needs".
        if (state is OptionInstall.Failed && state.error.kind == FetchErrorKind.CANCELLED) {
            installs = installs - optionId; pending = pending.filterValues { it != optionId }; return
        }
        installs = installs + (optionId to state)
        if (state is OptionInstall.Failed || state is OptionInstall.NoSpace) pending = pending.filterValues { it != optionId }
    }

    override fun onCleaned(optionId: String, freedMb: Int) { cleaned = cleaned + (optionId to freedMb) }

    override fun onRestartNeeded(tokens: List<String>) { if (tokens.isNotEmpty()) { restartTokens = restartTokens + tokens; restartNeeded = true } }

    /** The studio is closing (after Skip or Done, or when it is left). */
    fun leave() = backend.leavePreview()

    // ---------- internals ----------

    /** Runs [block] as one undoable change: remembers the state before it for Compare. */
    private fun change(block: () -> Unit) {
        val before = choices
        block()
        if (choices != before) previous = before
    }

    private fun setChoice(area: LookArea, optionId: String) {
        var next = choices + (area to optionId)
        val adjustments = mutableListOf<Adjustment>()
        if (area == WIDGETS) {
            val forced = data.forcedAppearance(optionId)
            val target = forced?.let { LookData.id(APPEARANCE, it) }
            if (target != null && next[APPEARANCE] != target && data.option(target) != null) {
                adjustments += Adjustment(APPEARANCE, next[APPEARANCE].orEmpty(), target, "${data.option(optionId)?.name} has one variant only, so Appearance is now ${data.option(target)?.name}.")
                next = next + (APPEARANCE to target)
            }
        }
        if (area == APPEARANCE) {
            val widgets = next[WIDGETS]
            val forced = data.forcedAppearance(widgets)
            val fallback = data.defaults[WIDGETS]
            if (forced != null && optionId != LookData.id(APPEARANCE, forced) && fallback != null && fallback != widgets) {
                adjustments += Adjustment(WIDGETS, widgets.orEmpty(), fallback, "${data.option(widgets!!)?.name} has one variant only, so Widgets are now ${data.option(fallback)?.name}.")
                next = next + (WIDGETS to fallback)
            }
        }
        val before = choices
        choices = next
        notes = adjustments
        for ((a, o) in next) if (before[a] != o) { backend.applyArea(a, o); markRestart(o) }
    }

    private fun markRestart(optionId: String) {
        val o = data.option(optionId) ?: return
        if (!o.live) { restartNeeded = true; restartAreas = restartAreas + o.area.tab }
    }

    companion object {
        /** "+12 MB download, 38 MB on disk" (the download part is left out for options that arrive with the app). */
        fun sizeText(s: Size): String = when {
            s.isZero -> "No download"
            s.downloadMb == 0 -> "${s.diskMb} MB on disk"
            else -> "+${s.downloadMb} MB download, ${s.diskMb} MB on disk"
        }
    }
}
