package dev.androkern.app.setup.look

import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.setup.look.LookArea.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookStudioModelTest {
    private fun id(a: LookArea, k: String) = LookCatalog.id(a, k)
    private fun make(free: Int = 4000, saved: Map<LookArea, String> = emptyMap()): Pair<LookStudioModel, FakeLookBackend> {
        val b = FakeLookBackend(free = free, saved = saved)
        return LookStudioModel(b) to b
    }

    // ---------- catalog ----------

    @Test fun catalogIsConsistent() {
        for (a in LookArea.values()) if (a.hasOptions) assertTrue(LookCatalog.options(a).isNotEmpty(), a.name)
        val ids = LookCatalog.options.values.flatten().map { it.id }
        assertEquals(ids.size, ids.toSet().size, "option ids are unique")
        for (o in LookCatalog.options.values.flatten()) {
            assertTrue(o.swatch.isNotEmpty() && o.swatch.size <= 5, o.id)
            for (p in o.packs) assertNotNull(LookCatalog.packs[p], "${o.id} pack $p")
        }
        for ((a, d) in LookCatalog.defaults) assertEquals(a, LookCatalog.option(d)?.area)
    }

    @Test fun everyPresetUsesRealOptionsAndCoversAllAreas() {
        assertEquals(10, LookCatalog.presets.size)
        for (p in LookCatalog.presets) {
            assertEquals(LookCatalog.defaults.keys, p.choices.keys, p.id)
            for ((a, o) in p.choices) assertEquals(a, LookCatalog.option(o)?.area, "${p.id} $o")
            assertTrue(LookCatalog.accents.any { it.id == p.accent }, p.id)
            // A preset never breaks the rules: a fixed-dark widget theme comes with Dark.
            if (p.choices[WIDGETS] in LookCatalog.FIXED_DARK_WIDGETS) assertEquals(id(APPEARANCE, "dark"), p.choices[APPEARANCE], p.id)
        }
        assertEquals(listOf("AndroKern Dark", "AndroKern Light", "Material", "Dock", "Taskbar", "Nord", "Mocha", "Classic", "High contrast", "Tablet XL"), LookCatalog.presets.map { it.name })
    }

    @Test fun stillsExistForEveryPreset() {
        val dir = java.io.File("src/main/res/drawable-nodpi")
        for (p in LookCatalog.presets) assertTrue(java.io.File(dir, "look_still_${p.look.replace('-', '_')}.webp").exists(), p.look)
    }

    @Test fun specMapCoversEveryOption() {
        for (o in LookCatalog.options.values.flatten()) {
            val c = LookSpecMap.choices(o.id)
            assertTrue(c.isNotEmpty(), o.id)
            for (s in c) assertTrue(Regex("[a-z0-9-]{1,40}").matches(s.option), "${o.id} -> ${s.option}")
        }
        assertEquals(listOf(SpecChoice("font", "inter"), SpecChoice("mono", "jetbrains-mono")), LookSpecMap.choices(id(FONTS, "inter")))
        assertEquals(mapOf("cursor.size" to 48), LookSpecMap.sizes(id(CURSOR, "adwaita-xl")))
        assertEquals(SpecChoice("panel", "top-bar-dock"), LookSpecMap.choices(id(PANEL, "dock")).single())
        assertEquals(SpecChoice("chrome", "androkern"), LookSpecMap.choices(id(WINDOWS, "rounded")).single())
    }

    // ---------- selection ----------

    @Test fun startsAtDefaultsAndNothingIsCustomised() {
        val (m, _) = make()
        assertEquals(LookCatalog.defaults, m.choices)
        assertEquals(0, m.customisedCount)
        assertNull(m.previous)
    }

    @Test fun savedChoicesAreRestored() {
        val (m, _) = make(saved = mapOf(ICONS to id(ICONS, "tango")))
        assertEquals(id(ICONS, "tango"), m.choice(ICONS))
        assertTrue(m.customised(ICONS))
    }

    @Test fun selectingAnInstalledOptionAppliesAtOnceAndKeepsThePrevious() {
        val (m, b) = make()
        assertTrue(m.select(id(ICONS, "tango")))
        assertEquals(id(ICONS, "tango"), m.choice(ICONS))
        assertEquals(listOf("apply:ICONS=${id(ICONS, "tango")}"), b.log)
        assertEquals(LookCatalog.defaults, m.previous)
        assertTrue(m.customised(ICONS))
        assertFalse(m.select(id(ICONS, "tango")), "selecting the same option again changes nothing")
        assertEquals(1, b.log.size)
    }

    @Test fun unknownOptionIsIgnored() {
        val (m, b) = make()
        assertFalse(m.select("nope.nothing")); assertTrue(b.log.isEmpty())
    }

    // ---------- installs ----------

    @Test fun selectingAnOptionWithADownloadInstallsThenApplies() {
        val (m, b) = make()
        val dock = id(ICONS, "elementary")
        assertIs<OptionInstall.Needs>(m.installOf(dock))
        assertEquals("+35 MB", m.sizeLabel(dock))
        assertTrue(m.select(dock))
        assertEquals(listOf("install:$dock"), b.log)
        assertIs<OptionInstall.Installing>(m.installOf(dock))
        assertEquals(id(ICONS, "adwaita"), m.choice(ICONS), "the old icons stay until the install is done")
        assertTrue(m.isPending(dock)); assertTrue(m.busy)
        b.progress(dock, .5f)
        assertEquals(OptionInstall.Installing(.5f), m.installOf(dock))
        b.finish(dock)
        assertEquals(dock, m.choice(ICONS))
        assertFalse(m.busy)
        assertEquals(OptionInstall.Ready, m.installOf(dock))
        assertEquals("Already installed", m.sizeLabel(dock))
        assertEquals("apply:ICONS=$dock", b.log.last())
    }

    @Test fun aFailedInstallKeepsThePreviousChoiceAndRetryWorks() {
        val (m, b) = make()
        val o = id(ICONS, "elementary")
        m.select(o); b.fail(o, "No network.")
        assertEquals(OptionInstall.Failed("No network."), m.installOf(o))
        assertEquals(id(ICONS, "adwaita"), m.choice(ICONS))
        assertFalse(m.busy)
        m.retry(o)
        assertIs<OptionInstall.Installing>(m.installOf(o))
        assertEquals(2, b.log.count { it == "install:$o" })
        b.finish(o)
        assertEquals(o, m.choice(ICONS))
    }

    @Test fun cancelStopsTheInstallAndLeavesTheChoice() {
        val (m, b) = make()
        val o = id(ICONS, "elementary")
        m.select(o); m.cancel(o)
        assertEquals("cancel:$o", b.log.last())
        assertIs<OptionInstall.Needs>(m.installOf(o))
        assertFalse(m.busy)
        assertEquals(id(ICONS, "adwaita"), m.choice(ICONS))
    }

    @Test fun notEnoughSpaceBlocksTheInstallAndTellsHowMuch() {
        val (m, b) = make(free = 150)
        val o = id(ICONS, "papirus")
        assertFalse(m.select(o))
        val s = assertIs<OptionInstall.NoSpace>(m.installOf(o))
        assertEquals(187 + LOOK_SPACE_MARGIN_MB, s.needMb); assertEquals(150, s.freeMb)
        assertTrue(b.log.isEmpty())
        // The user frees space: retry installs.
        b.free = 2000
        m.retry(o)
        assertIs<OptionInstall.Installing>(m.installOf(o))
    }

    @Test fun choosingAnotherOptionInTheSameAreaCancelsTheWaitingDownload() {
        val (m, b) = make()
        val a = id(ICONS, "elementary")
        m.select(a)
        assertTrue(m.select(id(ICONS, "tango")))
        assertTrue(b.log.contains("cancel:$a"))
        assertEquals(id(ICONS, "tango"), m.choice(ICONS))
        assertFalse(m.busy)
    }

    // ---------- sizes ----------

    @Test fun sizesIncludeSharedPacksAndFollowPendingChoices() {
        val (m, _) = make()
        // Orchis and Arc each carry the GTK engines pack (2 MB) in their own size.
        m.applyPreset("material")
        val orchis = id(WIDGETS, "orchis")
        assertEquals(15, m.sizeMb(orchis)); assertEquals(10, m.sizeMb(id(WIDGETS, "arc")))
        assertEquals(15 + 6, m.totalMb(), "material: orchis 15 + roboto 6")
        m.select(id(WIDGETS, "arc"))
        assertEquals(10 + 6, m.totalMb(), "arc replaced orchis as the pending choice")
    }

    @Test fun totalIsZeroWhenEverythingIsInstalled() {
        val (m, _) = make()
        assertEquals(0, m.totalMb())
        assertEquals("Already installed", m.sizeLabel(id(ICONS, "tango")))
    }

    // ---------- rules ----------

    @Test fun fixedDarkWidgetsPullAppearanceToDark() {
        val (m, _) = make()
        m.select(id(APPEARANCE, "light"))
        assertEquals(id(APPEARANCE, "light"), m.choice(APPEARANCE))
        m.select(id(WIDGETS, "nord"))
        assertEquals(id(APPEARANCE, "dark"), m.choice(APPEARANCE))
        assertEquals(1, m.notes.size); assertEquals(APPEARANCE, m.notes[0].area)
    }

    @Test fun lightPullsFixedDarkWidgetsBackToAndroKern() {
        val (m, _) = make()
        m.select(id(WIDGETS, "dracula"))
        assertNotNull(m.disabledReason(id(APPEARANCE, "light")))
        assertNull(m.disabledReason(id(APPEARANCE, "dark")))
        m.select(id(APPEARANCE, "light"))
        assertEquals(id(WIDGETS, "androkern"), m.choice(WIDGETS))
        assertEquals(id(APPEARANCE, "light"), m.choice(APPEARANCE))
        assertEquals(WIDGETS, m.notes.single().area)
        assertNull(m.disabledReason(id(APPEARANCE, "light")))
    }

    @Test fun accentOnlyWorksWithAndroKernWidgets() {
        val (m, b) = make()
        assertTrue(m.accentEnabled)
        m.chooseAccent("purple"); assertEquals("purple", m.accent); assertEquals("accent:purple", b.log.last())
        m.select(id(WIDGETS, "nord"))
        assertFalse(m.accentEnabled)
        val n = b.log.size
        m.chooseAccent("blue"); assertEquals("purple", m.accent); assertEquals(n, b.log.size)
        m.chooseAccent("not-a-colour"); assertEquals("purple", m.accent)
    }

    @Test fun softHintsNeverBlock() {
        val (m, _) = make()
        m.select(id(PANEL, "dock"))
        assertNotNull(m.hint(PANEL)); assertEquals(id(PANEL, "dock"), m.choice(PANEL))
    }

    @Test fun panelSizeAppliesAndIsCustomised() {
        val (m, b) = make()
        m.chooseSize(PanelSize.L)
        assertEquals(PanelSize.L, m.panelSize); assertEquals("panel:L", b.log.last()); assertTrue(m.customised(PANEL))
        assertEquals(64, m.panelSize.px)
    }

    @Test fun restartNoteAppearsForRestartAreasAndClearsAfterRestart() {
        val (m, b) = make()
        m.select(id(ICONS, "tango"))
        assertFalse(m.restartNeeded, "icons are live")
        m.select(id(CURSOR, "dmz-white")) // needs a download first
        b.finish(id(CURSOR, "dmz-white"))
        assertTrue(m.restartNeeded); assertEquals(setOf(CURSOR), m.restartAreasNow)
        m.restartApps()
        assertEquals(1, b.restarts); assertFalse(m.restartNeeded)
        m.restartApps(); assertEquals(1, b.restarts, "nothing to restart")
    }

    // ---------- presets ----------

    @Test fun presetSetsEveryAreaAtOnceAsOneChange() {
        val (m, b) = make()
        m.applyPreset("androkern-light")
        assertEquals(id(APPEARANCE, "light"), m.choice(APPEARANCE))
        assertEquals(id(WALLPAPER, "plain-light"), m.choice(WALLPAPER))
        assertEquals(LookCatalog.defaults, m.previous, "one undo step for the whole preset")
        assertTrue(b.log.none { it.startsWith("install") })
    }

    @Test fun presetWithDownloadsStartsThemAllAndAppliesTheInstalledPartAtOnce() {
        val (m, b) = make()
        m.applyPreset("dock")
        assertEquals(id(WINDOWS, "mac"), m.choice(WINDOWS), "on-device parts switch now")
        assertEquals(id(ICONS, "adwaita"), m.choice(ICONS), "icons wait for elementary")
        assertEquals(setOf(id(WIDGETS, "orchis"), id(ICONS, "elementary")), b.installing)
        assertEquals(15 + 35, m.totalMb())
        b.finish(id(WIDGETS, "orchis")); b.finish(id(ICONS, "elementary"))
        assertEquals(id(WIDGETS, "orchis"), m.choice(WIDGETS)); assertEquals(id(ICONS, "elementary"), m.choice(ICONS))
        assertFalse(m.busy)
    }

    @Test fun presetThenTweakOneArea() {
        val (m, _) = make()
        m.applyPreset("nord")
        m.select(id(WALLPAPER, "plain-dark"))
        assertEquals(id(WALLPAPER, "plain-dark"), m.choice(WALLPAPER)); assertEquals(id(WIDGETS, "nord"), m.choice(WIDGETS))
    }

    @Test fun presetWithNotEnoughSpaceReportsItAndAppliesTheRest() {
        val (m, b) = make(free = 250)
        m.applyPreset("dock") // needs 50 MB + margin 200 = 250: fits exactly
        assertTrue(m.busy)
        val (m2, _) = make(free = 240)
        m2.applyPreset("dock")
        assertIs<OptionInstall.NoSpace>(m2.installOf(id(ICONS, "elementary")))
        assertEquals(id(WINDOWS, "mac"), m2.choice(WINDOWS))
        assertEquals(setOf(WIDGETS), m2.pending.keys, "only what fits keeps downloading")
    }

    // ---------- reset, skip, done ----------

    @Test fun resetReturnsToDefaultsWithoutDownloads() {
        val (m, b) = make()
        m.applyPreset("androkern-light"); m.chooseAccent("blue"); m.chooseSize(PanelSize.L)
        m.reset()
        assertEquals(LookCatalog.defaults, m.choices); assertEquals("green", m.accent); assertEquals(PanelSize.M, m.panelSize)
        assertEquals(0, m.customisedCount)
        assertTrue(b.log.none { it.startsWith("install") })
    }

    @Test fun resetCancelsPendingDownloads() {
        val (m, b) = make()
        val o = id(ICONS, "elementary")
        m.select(o); m.reset()
        assertTrue(b.log.contains("cancel:$o")); assertFalse(m.busy)
    }

    @Test fun skipNeverBlocksAndNeverAsks() {
        val (m, b) = make()
        m.select(id(ICONS, "elementary")) // download in flight
        m.skip()
        assertTrue(m.finished && m.skipped); assertTrue(b.skipped); assertTrue(b.decided())
    }

    @Test fun doneCommitsAndDropsPendingDownloads() {
        val (m, b) = make()
        val o = id(ICONS, "elementary")
        m.select(o); m.select(id(WALLPAPER, "aurora"))
        m.done()
        assertTrue(m.finished); assertFalse(m.skipped); assertTrue(b.committed)
        assertTrue(b.log.contains("cancel:$o")); assertEquals(id(WALLPAPER, "aurora"), m.choice(WALLPAPER))
    }

    // ---------- compare ----------

    @Test fun peekShowsThePreviousStateAndReleaseRestores() {
        val (m, b) = make()
        assertFalse(m.startPeek(), "nothing to compare yet")
        m.select(id(WALLPAPER, "aurora"))
        assertTrue(m.startPeek()); assertTrue(m.peeking)
        assertEquals(id(WALLPAPER, "androkern-hex"), m.shown[WALLPAPER]); assertEquals(id(WALLPAPER, "aurora"), m.choice(WALLPAPER))
        assertEquals("apply:WALLPAPER=${id(WALLPAPER, "androkern-hex")}", b.log.last())
        m.endPeek()
        assertFalse(m.peeking); assertEquals(id(WALLPAPER, "aurora"), m.shown[WALLPAPER])
        assertEquals("apply:WALLPAPER=${id(WALLPAPER, "aurora")}", b.log.last())
    }

    @Test fun aChangeWhilePeekingEndsThePeekFirst() {
        val (m, _) = make()
        m.select(id(WALLPAPER, "aurora")); m.startPeek()
        m.select(id(ICONS, "tango"))
        assertFalse(m.peeking); assertEquals(id(ICONS, "tango"), m.choice(ICONS)); assertEquals(id(WALLPAPER, "aurora"), m.choice(WALLPAPER))
    }

    // ---------- layout and preview state ----------

    @Test fun layoutKinds() {
        assertEquals(LookLayoutKind.SideBySide, LookLayout.kind(1280, 800))
        assertEquals(LookLayoutKind.SideBySide, LookLayout.kind(900, 1400), "wide portrait tablet")
        assertEquals(LookLayoutKind.SideBySide, LookLayout.kind(720, 400), "landscape phone/small tablet")
        assertEquals(LookLayoutKind.Stacked, LookLayout.kind(360, 780))
        assertEquals(LookLayoutKind.Stacked, LookLayout.kind(700, 1000))
        assertEquals(256, LookLayout.previewHeightDp(640)); assertEquals(160, LookLayout.previewHeightDp(200)); assertEquals(360, LookLayout.previewHeightDp(2000))
    }

    @Test fun previewStateFollowsTheSession() {
        assertIs<PreviewState.Unavailable>(previewStateFor(DesktopState.Running, available = false, startRequested = true))
        assertEquals(PreviewState.Live, previewStateFor(DesktopState.Running, true, false))
        assertEquals(PreviewState.Starting, previewStateFor(DesktopState.Starting, true, false))
        assertEquals(PreviewState.NotStarted, previewStateFor(DesktopState.Stopped, true, false))
        assertEquals(PreviewState.Starting, previewStateFor(DesktopState.Stopped, true, true), "the moment between the tap and the service")
        assertEquals(PreviewState.Unavailable("boom"), previewStateFor(DesktopState.Failed("boom"), true, true))
    }

    @Test fun stillFollowsTheChoices() {
        for (p in LookCatalog.presets) assertEquals(p.look, stillFor(p.choices), p.id)
        val m = make().first
        assertEquals("androkern-dark", stillFor(m.choices))
        m.applyPreset("nord"); m.select(id(WALLPAPER, "plain-dark"))
        assertEquals("nord", stillFor(m.choices))
    }
}
