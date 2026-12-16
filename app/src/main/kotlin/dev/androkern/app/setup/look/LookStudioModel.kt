package dev.androkern.app.setup.look

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.setup.look.LookArea.*

/** Free space kept back after an install, in MB (the same margin the desktop add-on uses). */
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

/** The still (real render of the nearest look) for the current choices: the preset that matches most areas wins; ties go to widgets. */
fun stillFor(choices: Map<LookArea, String>): String {
    var best = LookCatalog.presets.first()
    var bestScore = -1
    for (p in LookCatalog.presets) {
        val score = p.choices.count { (a, id) -> choices[a] == id } * 2 + (if (p.choices[WIDGETS] == choices[WIDGETS]) 1 else 0) + (if (p.choices[PANEL] == choices[PANEL]) 1 else 0)
        if (score > bestScore) { best = p; bestScore = score }
    }
    return best.look
}

/**
 * The state of the studio and every rule that changes it. Pure apart from compose state holders and the [backend] calls, so it
 * is unit-tested on the host.
 *
 * Flow: [select] applies live when the option is on the device, otherwise checks space and starts its install; the choice is
 * applied when the install reports Ready ([LookBackendListener]). [previous] is the state before the latest change, shown while
 * [peeking] (hold the preview). [skip] and [done] end the step; neither blocks on anything.
 */
class LookStudioModel(private val backend: LookBackend) : LookBackendListener {
    var choices by mutableStateOf(LookCatalog.defaults); private set
    var accent by mutableStateOf(LookCatalog.DEFAULT_ACCENT); private set
    var panelSize by mutableStateOf(LookCatalog.DEFAULT_PANEL_SIZE); private set
    var installs by mutableStateOf<Map<String, OptionInstall>>(emptyMap()); private set
    /** Choices waiting for their download, per area. */
    var pending by mutableStateOf<Map<LookArea, String>>(emptyMap()); private set
    var previous by mutableStateOf<Map<LookArea, String>?>(null); private set
    var peeking by mutableStateOf(false); private set
    var notes by mutableStateOf<List<Adjustment>>(emptyList()); private set
    var restartNeeded by mutableStateOf(false); private set
    var appsChoice by mutableStateOf<Set<String>>(emptySet())
    var finished by mutableStateOf(false); private set
    var skipped by mutableStateOf(false); private set
    var freeMb by mutableStateOf(backend.freeMb()); private set
    private var installedPacks by mutableStateOf(backend.installedPacks())
    private var restartAreas = emptySet<LookArea>()

    init {
        backend.listener = this
        val saved = backend.savedChoices()
        if (saved.isNotEmpty()) choices = LookCatalog.defaults + saved.filterValues { LookCatalog.option(it) != null }
        backend.savedAccent()?.takeIf { a -> LookCatalog.accents.any { it.id == a } }?.let { accent = it }
        backend.savedPanelSize()?.let { panelSize = it }
    }

    /** What the preview shows right now: the previous choices while holding, the current ones otherwise. */
    val shown: Map<LookArea, String> get() = if (peeking) previous ?: choices else choices

    fun choice(area: LookArea): String? = choices[area]
    fun isSelected(optionId: String): Boolean = LookCatalog.option(optionId)?.let { choices[it.area] == optionId } == true
    fun isPending(optionId: String): Boolean = LookCatalog.option(optionId)?.let { pending[it.area] == optionId } == true

    // ---------- sizes ----------

    /** Packs of [optionId] not on the device yet. */
    fun missingPacks(optionId: String): List<Pack> =
        LookCatalog.option(optionId)?.packs.orEmpty().filter { it !in installedPacks }.mapNotNull { LookCatalog.packs[it] }

    /** MB a download of [optionId] needs together with the other areas' pending downloads (a shared pack counts once). */
    private fun needWith(area: LookArea, optionId: String, others: Map<LookArea, String> = pending): Int =
        (others.filterKeys { it != area }.values + optionId).flatMap { missingPacks(it) }.distinctBy { it.id }.sumOf { it.mb }

    /** MB to download for one option (0 when it is on the device). */
    fun sizeMb(optionId: String): Int = missingPacks(optionId).sumOf { it.mb }

    /** The line on a card: "Already installed" or "+12 MB". */
    fun sizeLabel(optionId: String): String = sizeMb(optionId).let { if (it == 0) "Already installed" else "+$it MB" }

    /** MB still to download for all current and pending choices, a pack shared by two choices counted once. */
    fun totalMb(): Int {
        val ids = (choices + pending).values
        return ids.flatMap { missingPacks(it) }.distinctBy { it.id }.sumOf { it.mb }
    }

    /** Install state of one option as the card shows it. */
    fun installOf(optionId: String): OptionInstall {
        installs[optionId]?.let { if (it !is OptionInstall.Ready) return it }
        val need = sizeMb(optionId)
        return if (missingPacks(optionId).isEmpty()) OptionInstall.Ready else OptionInstall.Needs(need)
    }

    // ---------- rules ----------

    val accentEnabled: Boolean get() = LookCatalog.accentEnabled(choices[WIDGETS])
    /** Why [optionId] is greyed out, or null. Only Appearance Light/Automatic can be (a fixed-dark widget theme is chosen). */
    fun disabledReason(optionId: String): String? {
        val o = LookCatalog.option(optionId) ?: return null
        if (o.area == APPEARANCE && o.id != LookCatalog.id(APPEARANCE, "dark") && !LookCatalog.lightAllowed(choices[WIDGETS])) return "Choosing this switches Widgets to AndroKern."
        return null
    }

    fun hint(area: LookArea): String? = choices[area]?.let { LookCatalog.hint(area, it, choices) }

    // ---------- actions ----------

    /** Selects [optionId]. Returns false when nothing changed (already chosen, unknown, or no space). */
    fun select(optionId: String): Boolean {
        val o = LookCatalog.option(optionId) ?: return false
        if (peeking) endPeek()
        if (choices[o.area] == optionId && pending[o.area] == null) return false
        if (choices[o.area] == optionId) { cancelPending(o.area); return true }
        if (pending[o.area] == optionId && installs[optionId] is OptionInstall.Installing) return false
        notes = emptyList()
        refresh()
        cancelPending(o.area)
        if (missingPacks(optionId).isEmpty()) { change { setChoice(o.area, optionId) }; return true }
        val need = needWith(o.area, optionId) + LOOK_SPACE_MARGIN_MB
        if (freeMb < need) {
            installs = installs + (optionId to OptionInstall.NoSpace(need, freeMb)); return false
        }
        pending = pending + (o.area to optionId)
        installs = installs + (optionId to OptionInstall.Installing(null))
        backend.install(optionId)
        return true
    }

    /** Drops the waiting download of [area] (the user picked something else), stopping it unless another area needs the same option. */
    private fun cancelPending(area: LookArea) {
        val id = pending[area] ?: return
        pending = pending - area
        if (installs[id] is OptionInstall.Installing && id !in pending.values) { backend.cancelInstall(id); installs = installs - id }
    }

    /** Retries a failed install (or a "no space" after the user freed some). */
    fun retry(optionId: String) {
        if (LookCatalog.option(optionId) == null) return
        installs = installs - optionId
        select(optionId)
    }

    fun cancel(optionId: String) {
        val o = LookCatalog.option(optionId) ?: return
        if (installs[optionId] !is OptionInstall.Installing) return
        backend.cancelInstall(optionId)
        installs = installs - optionId
        if (pending[o.area] == optionId) pending = pending - o.area
    }

    /** Applies a preset: every area at once, counted as one change for Compare. Downloads for missing packs start together. */
    fun applyPreset(id: String) {
        val p = LookCatalog.preset(id) ?: return
        if (peeking) endPeek()
        notes = emptyList(); refresh()
        val before = choices
        val next = LookCatalog.defaults + p.choices
        // Areas whose option is on the device switch now; the rest wait for their download (or report no space).
        var applied = choices
        val newPending = pending.toMutableMap()
        for ((area, optionId) in next) {
            if (applied[area] == optionId) { newPending.remove(area); continue }
            if (missingPacks(optionId).isEmpty()) { applied = applied + (area to optionId); newPending.remove(area); continue }
            startOrBlock(area, optionId, newPending)
        }
        pending = newPending
        if (applied != before) { previous = before; choices = applied; for ((a, o) in applied) if (before[a] != o) { backend.applyArea(a, o); markRestart(a, o) } }
        if (accent != p.accent) { accent = p.accent; backend.applyAccent(p.accent) }
        if (panelSize != p.panelSize) { panelSize = p.panelSize; backend.applyPanelSize(p.panelSize) }
    }

    private fun startOrBlock(area: LookArea, optionId: String, into: MutableMap<LookArea, String>) {
        val need = needWith(area, optionId, into) + LOOK_SPACE_MARGIN_MB
        if (freeMb < need) { installs = installs + (optionId to OptionInstall.NoSpace(need, freeMb)); return }
        into[area] = optionId
        if (installs[optionId] !is OptionInstall.Installing) { installs = installs + (optionId to OptionInstall.Installing(null)); backend.install(optionId) }
    }

    fun chooseAccent(id: String) {
        if (!accentEnabled || accent == id || LookCatalog.accents.none { it.id == id }) return
        accent = id; backend.applyAccent(id)
    }

    fun chooseSize(size: PanelSize) { if (panelSize != size) { panelSize = size; backend.applyPanelSize(size) } }

    /** Back to the defaults (the lite AndroKern Dark): nothing to download, so it is instant. */
    fun reset() {
        for (id in pending.values) if (installs[id] is OptionInstall.Installing) backend.cancelInstall(id)
        pending = emptyMap(); installs = installs.filterValues { it is OptionInstall.Ready }; notes = emptyList()
        val before = choices
        if (peeking) endPeek()
        if (before != LookCatalog.defaults) {
            previous = before; choices = LookCatalog.defaults
            for ((a, o) in LookCatalog.defaults) if (before[a] != o) { backend.applyArea(a, o); markRestart(a, o) }
        }
        if (accent != LookCatalog.DEFAULT_ACCENT) { accent = LookCatalog.DEFAULT_ACCENT; backend.applyAccent(accent) }
        if (panelSize != LookCatalog.DEFAULT_PANEL_SIZE) { panelSize = LookCatalog.DEFAULT_PANEL_SIZE; backend.applyPanelSize(panelSize) }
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

    /** Skip: ends the step with whatever is in place, never asks. */
    fun skip() { if (peeking) endPeek(); backend.skip(); skipped = true; finished = true }

    /** Done: commits the current choices. Pending downloads are cancelled (the choice stays on the previous option). */
    fun done() {
        if (peeking) endPeek()
        for (id in pending.values) if (installs[id] is OptionInstall.Installing) backend.cancelInstall(id)
        pending = emptyMap()
        backend.commit(); finished = true
    }

    fun restartApps() { if (restartNeeded) { backend.restartApps(); restartNeeded = false; restartAreas = emptySet() } }
    val restartAreasNow: Set<LookArea> get() = restartAreas

    /** True once the user changed anything from the defaults. */
    fun customised(area: LookArea): Boolean = when (area) {
        APPS -> false // the app choice belongs to the desktop add-on, it is not part of the look
        APPEARANCE -> choices[area] != LookCatalog.defaults[area] || accent != LookCatalog.DEFAULT_ACCENT
        PANEL -> choices[area] != LookCatalog.defaults[area] || panelSize != LookCatalog.DEFAULT_PANEL_SIZE
        else -> choices[area] != LookCatalog.defaults[area]
    }
    val customisedCount: Int get() = LookArea.values().count { customised(it) }
    val busy: Boolean get() = pending.isNotEmpty()

    /** Re-reads free space and installed packs (before a decision that depends on them). */
    fun refresh() { freeMb = backend.freeMb(); installedPacks = backend.installedPacks() }

    fun startPreview() = backend.startPreview()

    // ---------- engine callbacks ----------

    override fun onInstallState(optionId: String, state: OptionInstall) {
        val o = LookCatalog.option(optionId) ?: return
        if (state is OptionInstall.Ready) {
            refresh()
            installs = installs - optionId
            if (pending[o.area] == optionId) { pending = pending - o.area; change { setChoice(o.area, optionId) } }
            return
        }
        installs = installs + (optionId to state)
        if (state is OptionInstall.Failed || state is OptionInstall.NoSpace) pending = pending.filterValues { it != optionId }
    }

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
        val dark = LookCatalog.id(APPEARANCE, "dark")
        val androkern = LookCatalog.id(WIDGETS, "androkern")
        if (area == WIDGETS && optionId in LookCatalog.FIXED_DARK_WIDGETS && next[APPEARANCE] != dark) {
            adjustments += Adjustment(APPEARANCE, next[APPEARANCE].orEmpty(), dark, "${LookCatalog.option(optionId)?.name} is dark only, so Appearance is now Dark.")
            next = next + (APPEARANCE to dark)
        }
        if (area == APPEARANCE && optionId != dark && next[WIDGETS] in LookCatalog.FIXED_DARK_WIDGETS) {
            adjustments += Adjustment(WIDGETS, next[WIDGETS].orEmpty(), androkern, "${LookCatalog.option(next[WIDGETS]!!)?.name} is dark only, so Widgets are now AndroKern.")
            next = next + (WIDGETS to androkern)
        }
        val before = choices
        choices = next
        notes = adjustments
        for ((a, o) in next) if (before[a] != o) { backend.applyArea(a, o); markRestart(a, o) }
    }

    private fun markRestart(area: LookArea, optionId: String) {
        val o = LookCatalog.option(optionId) ?: return
        if (!o.live) { restartNeeded = true; restartAreas = restartAreas + area }
    }
}
