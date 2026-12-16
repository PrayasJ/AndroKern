package dev.androkern.app.setup.look

import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.setup.look.LookArea.*
import dev.androkern.installer.catalog.LookCatalog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The engine catalog as shipped in the repo (`catalog/looks`); the UI reads its options from it. */
object RepoCatalog {
    val looks: LookCatalog by lazy { LookCatalog.parse { File("../catalog/$it").readText() } }
}

class LookStudioModelTest {
    private fun id(a: LookArea, k: String) = LookData.id(a, k)
    private fun make(free: Int = 4000, saved: Map<LookArea, String> = emptyMap(), installed: Set<String> = emptySet()): Pair<LookStudioModel, FakeLookBackend> {
        val b = FakeLookBackend(RepoCatalog.looks, free = free, saved = saved, installed = installed)
        return LookStudioModel(b) to b
    }
    /** The first option of [area] that needs a fetch and is not forced to one appearance. */
    private fun fetchable(m: LookStudioModel, area: LookArea) = m.data.options(area).first { it.needsInstall }

    // ---------- catalog data ----------

    @Test fun everyTabHasOptionsFromTheEngineCatalog() {
        val d = LookData(RepoCatalog.looks)
        for (a in LookArea.tabs) if (a.hasOptions) assertTrue(d.options(a).isNotEmpty(), a.name)
        assertTrue(d.options(MONO).isNotEmpty())
        val ids = d.options.values.flatten().map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for ((a, o) in d.defaults) assertEquals(a, d.option(o)?.area)
        assertEquals(10, d.accents.size)
    }

    @Test fun popularPillsFollowTheCatalogRank() {
        val d = LookData(RepoCatalog.looks)
        for (o in d.options.values.flatten()) assertEquals(o.rank <= POPULAR_MAX_RANK, o.popular, o.id)
        for (a in LookArea.values()) if (a != APPS && d.has(a)) assertTrue(d.options(a).any { it.popular }, "$a has a popular option")
    }

    @Test fun sizesComeFromTheCatalogAndIconSetsAreTheBigOnes() {
        val d = LookData(RepoCatalog.looks)
        val papirus = d.option(id(ICONS, "papirus"))!!
        assertTrue(papirus.needsInstall); assertTrue(papirus.size.diskMb >= 150, "Papirus is the big download")
        assertTrue(papirus.size.downloadMb < papirus.size.diskMb)
        assertEquals(Size.ZERO, d.option(id(WIDGETS, "androkern"))!!.size)
        val biggestOther = d.options.filterKeys { it != ICONS }.values.flatten().maxOf { it.size.diskMb }
        assertTrue(d.options(ICONS).maxOf { it.size.diskMb } >= biggestOther, "icon themes are the largest downloads")
    }

    @Test fun everyPresetResolvesItsMainAreas() {
        val d = LookData(RepoCatalog.looks)
        assertEquals(listOf("AndroKern Dark", "AndroKern Light", "Material", "Dock", "Taskbar", "Nord", "Mocha", "Classic", "High contrast", "Tablet XL"), d.presets.map { it.name })
        for (p in d.presets) {
            val r = d.resolve(p)
            for (a in listOf(APPEARANCE, WIDGETS, ICONS, CURSOR, FONTS, MONO, PANEL, WINDOWS)) assertNotNull(r[a], "${p.id} $a")
            for ((a, o) in r) assertEquals(a, d.option(o)?.area, "${p.id} $o")
            // A preset keeps the one-variant rule: such a widget theme comes with its appearance.
            d.forcedAppearance(r[WIDGETS])?.let { assertEquals(id(APPEARANCE, it), r[APPEARANCE], p.id) }
            assertTrue(d.accents.any { it.hex.equals(p.accentHex, true) } || p.accentHex.matches(Regex("#[0-9A-Fa-f]{6}")))
        }
    }

    @Test fun stillsExistForEveryPreset() {
        val dir = File("src/main/res/drawable-nodpi")
        for (p in LookPresets.all) assertTrue(File(dir, "look_still_${p.look.replace('-', '_')}.webp").exists(), p.look)
    }

    @Test fun windowsOptionsCarryTheirChromeLine() {
        val d = LookData(RepoCatalog.looks)
        val mac = d.option(id(WINDOWS, "mac"))!!
        assertTrue(mac.chromeLine!!.startsWith("Buttons left"), mac.chromeLine)
        assertNull(d.option(id(WIDGETS, "orchis"))!!.chromeLine)
    }

    // ---------- chrome text (the live Windows preview) ----------

    @Test fun chromeTextFollowsTheWindowsOptionAndTheScheme() {
        val (m, _) = make()
        val rounded = m.chromeText()
        assertTrue(rounded.contains("version=1") && rounded.contains("scheme=dark"))
        m.select(id(WINDOWS, "mac"))
        val mac = m.chromeText()
        assertTrue(mac.contains("button.side=left") && mac.contains("button.style=circle"), mac)
        assertTrue(mac != rounded)
        m.select(id(APPEARANCE, "light"))
        assertTrue(m.chromeText().contains("scheme=light"))
    }

    @Test fun autoAppearanceFollowsThePhone() {
        val (m, _) = make()
        m.select(id(APPEARANCE, "auto"))
        m.updateSystemDark(true); assertTrue(m.chromeText().contains("scheme=dark"))
        m.updateSystemDark(false); assertTrue(m.chromeText().contains("scheme=light"))
    }

    @Test fun peekingShowsTheChromeOfTheBeforeState() {
        val (m, _) = make()
        val before = m.chromeText()
        m.select(id(WINDOWS, "mac")); val after = m.chromeText()
        m.startPeek(); assertEquals(before, m.chromeText()); m.endPeek(); assertEquals(after, m.chromeText())
    }

    // ---------- progress model ----------

    @Test fun stageLinesNameThePackageAndTheCount() {
        val p = FetchProgress(FetchStage.DOWNLOADING, bytesDone = 4_100_000, bytesTotal = 21_600_000, bytesPerSec = 3_200_000, itemIndex = 3, itemCount = 7, packages = listOf("orchis-gtk-theme"))
        assertEquals("Downloading 3 of 7 'orchis-gtk-theme'", p.stageLine)
        assertEquals("4.1 of 21.6 MB", p.bytesLine); assertEquals("3.2 MB/s", p.speedLine); assertEquals("4.1 of 21.6 MB at 3.2 MB/s", p.transferLine)
        assertEquals(18, p.percent); assertEquals(0.19f, p.fraction!!, 0.01f)
        assertEquals("Working out what to fetch", FetchProgress(FetchStage.RESOLVING).stageLine)
        assertEquals("Verifying", FetchProgress(FetchStage.VERIFYING).stageLine)
        assertEquals("Unpacking", FetchProgress(FetchStage.UNPACKING).stageLine)
        assertEquals("Installing orchis-gtk-theme and 1 more", FetchProgress(FetchStage.INSTALLING, packages = listOf("orchis-gtk-theme", "gnome-themes-extra")).stageLine)
        assertEquals("Applying", FetchProgress(FetchStage.APPLYING).stageLine)
        assertEquals("Downloading", FetchProgress(FetchStage.DOWNLOADING).stageLine)
    }

    @Test fun onlyADownloadWithAKnownTotalHasAFraction() {
        assertNull(FetchProgress(FetchStage.DOWNLOADING, bytesDone = 5).fraction, "unknown total")
        assertNull(FetchProgress(FetchStage.INSTALLING, bytesDone = 5, bytesTotal = 10).fraction, "not a download")
        assertEquals(1f, FetchProgress(FetchStage.DOWNLOADING, bytesDone = 15, bytesTotal = 10).fraction)
        assertNull(FetchProgress(FetchStage.DOWNLOADING).bytesLine, "before the first byte")
        assertEquals("4.0 MB", FetchProgress(FetchStage.DOWNLOADING, bytesDone = 4_000_000).bytesLine)
        assertNull(FetchProgress(FetchStage.VERIFYING, bytesDone = 4_000_000).transferLine)
    }

    @Test fun errorsReadInPlainLanguage() {
        assertTrue(FetchError(FetchErrorKind.NO_NETWORK).text.startsWith("No network"))
        assertEquals("Not enough space: needs 250 MB, 150 MB free.", FetchError(FetchErrorKind.NO_SPACE, needMb = 250, freeMb = 150).text)
        assertTrue(FetchError(FetchErrorKind.CHECKSUM).text.contains("checksum"))
        assertEquals("The mirror said no.", FetchError(FetchErrorKind.OTHER, "The mirror said no.").text)
    }

    @Test fun theEngineProgressReachesTheCardAndTheHeader() {
        val (m, b) = make()
        val o = fetchable(m, WIDGETS)
        m.select(o.id)
        val p = FetchProgress(FetchStage.DOWNLOADING, bytesDone = 1_000_000, bytesTotal = 4_000_000, itemIndex = 1, itemCount = 2, packages = listOf("x"))
        b.progress(o.id, p)
        assertEquals(OptionInstall.Installing(p), m.installOf(o.id))
        val (active, sample) = m.activeFetch()!!
        assertEquals(o.id, active.id); assertEquals(p, sample)
        b.progress(o.id, FetchProgress(FetchStage.APPLYING))
        assertEquals("Applying", m.activeFetch()!!.second.stageLine)
        b.finish(o.id)
        assertNull(m.activeFetch())
    }

    // ---------- sizes before selection, running total ----------

    @Test fun sizeLineShowsDownloadAndDiskBeforeSelecting() {
        val (m, _) = make()
        val o = m.data.option(id(ICONS, "papirus"))!!
        assertEquals("+${o.size.downloadMb} MB download, ${o.size.diskMb} MB on disk", m.sizeLine(o.id))
        assertEquals("Built in", m.sizeLine(id(WIDGETS, "androkern")))
        assertEquals("0 MB", "${Size.ZERO.diskMb} MB")
    }

    @Test fun theEnginesExactQuoteReplacesTheCatalogNumbers() {
        val (m, b) = make()
        val o = id(ICONS, "papirus")
        b.quotes = mapOf(o to Size(21, 181))
        assertEquals("+21 MB download, 181 MB on disk", m.sizeLine(o))
        assertEquals(Size(21, 181), m.sizeOf(o))
    }

    @Test fun runningTotalAddsWhatTheChoicesNeedAndDropsWhatLeaves() {
        val (m, b) = make()
        assertNull(m.totalLine()); assertEquals(Size.ZERO, m.totalAdded())
        val icons = fetchable(m, ICONS); val widgets = fetchable(m, WIDGETS)
        m.select(icons.id); m.select(widgets.id)
        assertEquals(icons.size + widgets.size, m.totalAdded())
        assertEquals("Added by your choices: ${LookStudioModel.sizeText(icons.size + widgets.size)}", m.totalLine())
        m.cancel(widgets.id)
        assertEquals(icons.size, m.totalAdded())
        b.finish(icons.id)
        assertEquals(Size.ZERO, m.totalAdded(), "fetched options cost nothing more")
        assertNull(m.totalLine())
    }

    @Test fun sizeTextWording() {
        assertEquals("+22 MB download, 183 MB on disk", LookStudioModel.sizeText(Size(22, 183)))
        assertEquals("12 MB on disk", LookStudioModel.sizeText(Size(0, 12)))
        assertEquals("No download", LookStudioModel.sizeText(Size.ZERO))
    }

    // ---------- selection and fetching ----------

    @Test fun startsAtDefaultsAndNothingIsCustomised() {
        val (m, _) = make()
        assertEquals(m.data.defaults, m.choices); assertEquals(0, m.customisedCount); assertNull(m.previous)
    }

    @Test fun selectingABuiltInOptionAppliesAtOnceAndKeepsThePrevious() {
        val (m, b) = make()
        val o = m.data.options(WALLPAPER).first { !it.needsInstall && it.id != m.choice(WALLPAPER) }
        assertTrue(m.select(o.id))
        assertEquals(o.id, m.choice(WALLPAPER)); assertEquals(listOf("apply:WALLPAPER=${o.id}"), b.log)
        assertEquals(m.data.defaults, m.previous); assertTrue(m.customised(WALLPAPER))
        assertFalse(m.select(o.id)); assertEquals(1, b.log.size)
    }

    @Test fun selectingAnOptionThatNeedsAFetchAsksTheEngineThenApplies() {
        val (m, b) = make()
        val o = fetchable(m, ICONS)
        assertIs<OptionInstall.Needs>(m.installOf(o.id))
        assertTrue(m.select(o.id))
        assertEquals(listOf("install:${o.id}"), b.log)
        assertIs<OptionInstall.Installing>(m.installOf(o.id))
        assertEquals(m.data.defaults[ICONS], m.choice(ICONS), "the old icons stay until the fetch is done")
        assertTrue(m.isPending(o.id) && m.busy)
        b.finish(o.id)
        assertEquals(o.id, m.choice(ICONS)); assertFalse(m.busy); assertEquals(OptionInstall.Ready, m.installOf(o.id))
        assertEquals("Already installed", m.sizeLine(o.id)); assertEquals("apply:ICONS=${o.id}", b.log.last())
    }

    @Test fun aFailedFetchKeepsThePreviousChoiceAndRetryWorks() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o); b.fail(o, FetchError(FetchErrorKind.CHECKSUM))
        assertIs<OptionInstall.Failed>(m.installOf(o)); assertEquals(m.data.defaults[ICONS], m.choice(ICONS)); assertFalse(m.busy)
        m.retry(o)
        assertIs<OptionInstall.Installing>(m.installOf(o)); assertEquals(2, b.log.count { it == "install:$o" })
        b.finish(o); assertEquals(o, m.choice(ICONS))
    }

    @Test fun noNetworkAndCancelledAreDifferent() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o); b.fail(o, FetchError(FetchErrorKind.NO_NETWORK))
        assertEquals(FetchErrorKind.NO_NETWORK, (m.installOf(o) as OptionInstall.Failed).error.kind)
        m.retry(o); b.fail(o, FetchError(FetchErrorKind.CANCELLED))
        assertIs<OptionInstall.Needs>(m.installOf(o), "a cancel is not an error"); assertFalse(m.busy)
    }

    @Test fun cancelStopsTheFetchAndLeavesTheChoice() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o); m.cancel(o)
        assertEquals("cancel:$o", b.log.last()); assertIs<OptionInstall.Needs>(m.installOf(o)); assertFalse(m.busy)
    }

    @Test fun notEnoughSpaceBlocksTheFetchAndTellsHowMuch() {
        val (m, b) = make(free = 150)
        val o = m.data.option(id(ICONS, "papirus"))!!
        assertFalse(m.select(o.id))
        val s = assertIs<OptionInstall.NoSpace>(m.installOf(o.id))
        assertEquals(o.size.diskMb + LOOK_SPACE_MARGIN_MB, s.needMb); assertEquals(150, s.freeMb)
        assertTrue(b.log.isEmpty())
        b.free = 5000; m.retry(o.id)
        assertIs<OptionInstall.Installing>(m.installOf(o.id))
    }

    @Test fun theEngineMayAlsoReportNoSpaceMidFetch() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o); b.fail(o, FetchError(FetchErrorKind.NO_SPACE, needMb = 300, freeMb = 120))
        assertEquals("Not enough space: needs 300 MB, 120 MB free.", (m.installOf(o) as OptionInstall.Failed).error.text)
    }

    @Test fun anotherChoiceInTheSameAreaCancelsTheWaitingFetch() {
        val (m, b) = make()
        val a = fetchable(m, ICONS).id
        m.select(a)
        val builtIn = m.data.options(ICONS).first { !it.needsInstall && it.id != m.choice(ICONS) }
        assertTrue(m.select(builtIn.id))
        assertTrue(b.log.contains("cancel:$a")); assertEquals(builtIn.id, m.choice(ICONS)); assertFalse(m.busy)
    }

    // ---------- cleanup ----------

    @Test fun cleanupResultShowsOnTheCardAndInTotal() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        assertNull(m.cleanedLine(o))
        m.select(o); b.finish(o); b.clean(o, 22)
        assertEquals("Cleaned up 22 MB", m.cleanedLine(o)); assertEquals(22, m.cleanedTotalMb)
        b.clean(o, 0); assertNull(m.cleanedLine(o), "nothing to report")
    }

    // ---------- done, review, keep for later ----------

    @Test fun doneWithNothingToReviewCommitsAtOnce() {
        val (m, b) = make()
        assertTrue(m.done())
        assertTrue(m.finished && b.committed); assertEquals(emptySet(), b.keptOnCommit)
    }

    @Test fun previewedButUnusedOptionsAreListedAndRemovedByDefault() {
        val (m, b) = make()
        val icons = fetchable(m, ICONS); val widgets = fetchable(m, WIDGETS)
        m.select(icons.id); b.finish(icons.id)
        m.select(widgets.id); b.finish(widgets.id)
        // The user went back to a built-in icon set: the fetched one is only previewed.
        val builtIn = m.data.options(ICONS).first { !it.needsInstall }
        m.select(builtIn.id)
        assertEquals(listOf(icons.id), m.previewedUnused().map { it.optionId })
        assertEquals(icons.size.diskMb, m.freedMb()); assertEquals(0, m.keptMb())
        assertFalse(m.done(), "the review opens first"); assertTrue(m.reviewing); assertFalse(m.finished)
        assertTrue(m.confirmDone())
        assertTrue(m.finished && b.committed); assertEquals(emptySet(), b.keptOnCommit, "default: removed")
    }

    @Test fun keepForLaterTogglesAndShowsWhatIsFreed() {
        val (m, b) = make()
        val icons = fetchable(m, ICONS)
        m.select(icons.id); b.finish(icons.id)
        m.select(m.data.options(ICONS).first { !it.needsInstall }.id)
        m.done()
        m.toggleKeep(icons.id)
        assertEquals(0, m.freedMb()); assertEquals(icons.size.diskMb, m.keptMb())
        m.toggleKeep(icons.id); assertEquals(icons.size.diskMb, m.freedMb())
        m.toggleKeep(icons.id)
        m.confirmDone()
        assertEquals(setOf(icons.id), b.keptOnCommit)
    }

    @Test fun aKeptOptionThatBecameSelectedIsNotListed() {
        val (m, b) = make()
        val icons = fetchable(m, ICONS)
        m.select(icons.id); b.finish(icons.id)
        m.toggleKeep(icons.id)
        assertTrue(m.previewedUnused().isEmpty())
        m.done(); assertEquals(emptySet(), b.keptOnCommit, "only previewed-unused ids are passed")
    }

    @Test fun backFromTheReviewReturnsToTheOptions() {
        val (m, b) = make()
        val icons = fetchable(m, ICONS)
        m.select(icons.id); b.finish(icons.id); m.select(m.data.options(ICONS).first { !it.needsInstall }.id)
        m.done(); m.backFromReview()
        assertFalse(m.reviewing); assertFalse(m.finished)
    }

    @Test fun doneDropsWaitingFetchesAndKeepsTheOldChoice() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o); m.done()
        assertTrue(b.log.contains("cancel:$o")); assertEquals(m.data.defaults[ICONS], m.choice(ICONS)); assertTrue(m.finished)
    }

    @Test fun skipNeverBlocksAndNeverAsks() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o)
        m.skip()
        assertTrue(m.finished && m.skipped && b.skipped && b.decided()); assertTrue(b.log.contains("cancel:$o"))
    }

    // ---------- rules ----------

    @Test fun aOneVariantWidgetThemePullsAppearanceToItsVariant() {
        val (m, _) = make()
        val dracula = id(WIDGETS, "dracula")
        m.select(id(APPEARANCE, "light"))
        m.select(dracula)
        assertEquals(id(APPEARANCE, "dark"), m.choice(APPEARANCE)); assertEquals(1, m.notes.size); assertEquals(APPEARANCE, m.notes[0].area)
    }

    @Test fun lightPullsOneVariantWidgetsBackToTheDefault() {
        val (m, _) = make()
        m.select(id(WIDGETS, "dracula"))
        assertNotNull(m.disabledReason(id(APPEARANCE, "light"))); assertNull(m.disabledReason(id(APPEARANCE, "dark")))
        m.select(id(APPEARANCE, "light"))
        assertEquals(m.data.defaults[WIDGETS], m.choice(WIDGETS)); assertEquals(id(APPEARANCE, "light"), m.choice(APPEARANCE))
        assertEquals(WIDGETS, m.notes.single().area); assertNull(m.disabledReason(id(APPEARANCE, "light")))
    }

    @Test fun accentFollowsTheCatalogAndIsIgnoredByFixedPalettes() {
        val (m, b) = make()
        val blue = m.data.accents.first { it.id == "blue" }
        assertTrue(m.accentEnabled)
        m.chooseAccent(blue.hex); assertEquals(blue.hex, m.accent); assertEquals("accent:${blue.hex}", b.log.last())
        val n = b.log.size
        m.chooseAccent("#123456"); assertEquals(blue.hex, m.accent); assertEquals(n, b.log.size)
    }

    @Test fun touchTextAndCursorSizesApplyAndCount() {
        val (m, b) = make()
        m.chooseTouch(PanelSize.L); m.chooseTextSize(13); m.chooseCursorSize(48)
        assertEquals(listOf("touch:L", "text:13", "cursor:48"), b.log)
        assertTrue(m.customised(PANEL) && m.customised(FONTS) && m.customised(CURSOR))
        assertEquals(64, m.touch.px)
    }

    @Test fun restartNoteForAreasThatApplyToNewApps() {
        val (m, b) = make()
        val restart = LookArea.values().flatMap { m.data.options(it) }.firstOrNull { !it.live && !it.needsInstall && it.id != m.choice(it.area) }
        if (restart == null) return // the catalog has none right now
        m.select(restart.id)
        assertTrue(m.restartNeeded); assertEquals(setOf(restart.area.tab), m.restartAreasNow)
        m.restartApps(); assertEquals(1, b.restarts); assertFalse(m.restartNeeded)
        m.restartApps(); assertEquals(1, b.restarts)
    }

    // ---------- presets, reset ----------

    @Test fun presetSetsEveryAreaAtOnceAsOneChange() {
        val (m, b) = make()
        m.applyPreset("androkern-light")
        assertEquals(id(APPEARANCE, "light"), m.choice(APPEARANCE))
        assertEquals(m.data.defaults, m.previous, "one undo step for the whole preset")
        assertTrue(b.log.none { it.startsWith("install") })
    }

    @Test fun presetWithFetchesStartsThemAllAndAppliesTheBuiltInPartAtOnce() {
        val (m, b) = make()
        m.applyPreset("dock")
        assertEquals(id(WINDOWS, "mac"), m.choice(WINDOWS), "built-in parts switch now")
        val fetches = b.installing.toSet()
        assertTrue(id(WIDGETS, "orchis") in fetches && id(ICONS, "elementary") in fetches, fetches.toString())
        assertEquals(m.data.defaults[ICONS], m.choice(ICONS), "icons wait for their fetch")
        for (o in fetches) b.finish(o)
        assertEquals(id(ICONS, "elementary"), m.choice(ICONS)); assertFalse(m.busy)
    }

    @Test fun presetThenTweakOneArea() {
        val (m, _) = make()
        m.applyPreset("nord")
        val w = m.data.options(WALLPAPER).first { it.id != m.choice(WALLPAPER) && !it.needsInstall }
        m.select(w.id)
        assertEquals(w.id, m.choice(WALLPAPER)); assertEquals(id(WIDGETS, "nord"), m.choice(WIDGETS))
    }

    @Test fun presetWithoutSpaceReportsItAndAppliesTheRest() {
        val (m, _) = make(free = 100)
        m.applyPreset("dock")
        assertIs<OptionInstall.NoSpace>(m.installOf(id(ICONS, "elementary")))
        assertEquals(id(WINDOWS, "mac"), m.choice(WINDOWS)); assertFalse(m.busy)
    }

    @Test fun resetReturnsToDefaultsWithoutDownloads() {
        val (m, b) = make()
        m.applyPreset("high-contrast"); m.chooseTouch(PanelSize.S)
        m.reset()
        assertEquals(m.data.defaults, m.choices); assertEquals(m.data.defaultAccent, m.accent); assertEquals(PanelSize.M, m.touch)
        assertEquals(11, m.textSize); assertEquals(32, m.cursorSize); assertEquals(0, m.customisedCount)
        assertTrue(b.log.none { it.startsWith("install") })
    }

    @Test fun resetCancelsPendingFetches() {
        val (m, b) = make()
        val o = fetchable(m, ICONS).id
        m.select(o); m.reset()
        assertTrue(b.log.contains("cancel:$o")); assertFalse(m.busy)
    }

    // ---------- compare ----------

    @Test fun peekShowsThePreviousStateAndReleaseRestores() {
        val (m, b) = make()
        assertFalse(m.startPeek(), "nothing to compare yet")
        val w = m.data.options(WALLPAPER).first { it.id != m.choice(WALLPAPER) && !it.needsInstall }
        val old = m.choice(WALLPAPER)!!
        m.select(w.id)
        assertTrue(m.startPeek() && m.peeking)
        assertEquals(old, m.shown[WALLPAPER]); assertEquals(w.id, m.choice(WALLPAPER)); assertEquals("apply:WALLPAPER=$old", b.log.last())
        m.endPeek()
        assertFalse(m.peeking); assertEquals(w.id, m.shown[WALLPAPER]); assertEquals("apply:WALLPAPER=${w.id}", b.log.last())
    }

    @Test fun aChangeWhilePeekingEndsThePeekFirst() {
        val (m, _) = make()
        val w = m.data.options(WALLPAPER).first { it.id != m.choice(WALLPAPER) && !it.needsInstall }
        m.select(w.id); m.startPeek()
        m.select(id(WINDOWS, "mac"))
        assertFalse(m.peeking); assertEquals(w.id, m.choice(WALLPAPER)); assertEquals(id(WINDOWS, "mac"), m.choice(WINDOWS))
    }

    // ---------- layout and preview ----------

    @Test fun layoutKinds() {
        assertEquals(LookLayoutKind.SideBySide, LookLayout.kind(1280, 800))
        assertEquals(LookLayoutKind.SideBySide, LookLayout.kind(900, 1400))
        assertEquals(LookLayoutKind.SideBySide, LookLayout.kind(720, 400))
        assertEquals(LookLayoutKind.Stacked, LookLayout.kind(360, 780))
        assertEquals(LookLayoutKind.Stacked, LookLayout.kind(700, 1000))
        assertEquals(256, LookLayout.previewHeightDp(640)); assertEquals(160, LookLayout.previewHeightDp(200)); assertEquals(360, LookLayout.previewHeightDp(2000))
    }

    @Test fun previewStateFollowsTheSession() {
        assertIs<PreviewState.Unavailable>(previewStateFor(DesktopState.Running, available = false, startRequested = true))
        assertEquals(PreviewState.Live, previewStateFor(DesktopState.Running, true, false))
        assertEquals(PreviewState.Starting, previewStateFor(DesktopState.Starting, true, false))
        assertEquals(PreviewState.NotStarted, previewStateFor(DesktopState.Stopped, true, false))
        assertEquals(PreviewState.Starting, previewStateFor(DesktopState.Stopped, true, true))
        assertEquals(PreviewState.Unavailable("boom"), previewStateFor(DesktopState.Failed("boom"), true, true))
    }

    @Test fun theChromeSceneIsTheFallbackAndTheWindowsTabPreview() {
        val failed = PreviewState.Unavailable("x")
        assertEquals(PreviewSurface.Live, surfaceFor(PreviewState.Live, windowsTab = true, compositorAvailable = true))
        assertEquals(PreviewSurface.ChromeScene, surfaceFor(PreviewState.NotStarted, windowsTab = true, compositorAvailable = true))
        assertEquals(PreviewSurface.Still, surfaceFor(PreviewState.NotStarted, windowsTab = false, compositorAvailable = true))
        assertEquals(PreviewSurface.ChromeScene, surfaceFor(failed, windowsTab = false, compositorAvailable = true))
        assertEquals(PreviewSurface.Still, surfaceFor(failed, windowsTab = true, compositorAvailable = false), "no compositor library: only the picture")
        assertEquals(PreviewSurface.Still, surfaceFor(PreviewState.Starting, windowsTab = true, compositorAvailable = true), "the service owns the compositor while it starts")
    }

    @Test fun stillFollowsTheChoices() {
        val (m, _) = make()
        val d = m.data
        for (id in listOf("nord", "mocha", "classic", "dock", "taskbar", "high-contrast")) assertEquals(id, stillFor(d, d.resolve(d.preset(id)!!)), id)
        assertEquals("androkern-dark", stillFor(d, m.choices))
        m.applyPreset("nord")
        assertEquals("nord", m.stillSlug())
    }
}
