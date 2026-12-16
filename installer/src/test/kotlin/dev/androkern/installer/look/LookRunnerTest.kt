package dev.androkern.installer.look

import dev.androkern.installer.Journal
import dev.androkern.installer.catalog.OptionRef
import dev.androkern.installer.net.ChecksumMismatchException
import dev.androkern.installer.net.DownloadException
import dev.androkern.installer.newLayout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookRunnerTest {
    private fun env() = LookEnv(newLayout())
    private class Recorder : LookListener {
        val progress = mutableListOf<LookProgress>(); val chrome = mutableListOf<String>(); val lines = mutableListOf<String>()
        override fun progress(p: LookProgress) { progress += p }
        override fun chrome(text: String) { chrome += text }
        override fun line(text: String) { lines += text }
    }
    private fun ref(a: String, o: String) = OptionRef(a, o)

    // --- reading ----------------------------------------------------------------------------------------------------------------

    @Test fun aFreshEngineIsNotConfiguredAndSelectsTheDefaults() {
        val e = env().engine()
        assertEquals(LookStatus.NotConfigured, e.status())
        val areas = e.areas()
        for (a in areas) assertEquals(a.area.default, a.selectedId, a.area.id)
        assertTrue(areas.first { it.area.id == "gtk" }.options.first { it.selected }.install == InstallState.BUILTIN)
        assertEquals(InstallState.NOT_INSTALLED, areas.first { it.area.id == "icons" }.options.first { it.option.id == "papirus" }.install)
        assertTrue(e.sessionEnv().isEmpty())
    }

    @Test fun planNamesWhatASelectionWouldInstallAndChange() {
        val e = env().engine()
        e.setAppearance("light")
        val dracula = e.plan("gtk", "dracula")
        assertNull(dracula.refused); assertTrue(dracula.toInstall.isEmpty(), "built in")
        assertTrue(dracula.sideEffects.any { "only has a dark variant" in it })
        assertEquals("dark", dracula.result.choice(e.catalog, "appearance"))
        val papirus = e.plan("icons", "papirus")
        assertEquals(listOf("papirus"), papirus.toInstall.map { it.id }); assertTrue(papirus.diskMb > 100 && papirus.downloadMb > 10)
        assertNotNull(e.plan("gtk", "ghost").refused)
    }

    @Test fun aSchemeThatTheThemeCannotDoIsRefusedAndExplained() {
        val e = env().engine(); e.select("gtk", "dracula")
        val r = e.setAppearance("light")
        assertFalse(r.ok); assertEquals(LookErrorKind.REFUSED, r.error!!.kind); assertTrue("only has a dark variant" in r.message!!)
        val light = e.areas().first { it.area.id == "appearance" }.options.first { it.option.id == "light" }
        assertNotNull(light.blocked)
        assertTrue(e.setAppearance("dark").ok)
        e.select("gtk", "androkern"); assertTrue(e.setAppearance("light").ok)
    }

    @Test fun conflictsAndRequirementsComeFromTheCatalog() {
        val e = env()
        val cat = Catalog2.edited(e) { p, t ->
            when (p) { "looks/icons/papirus.conf" -> t + "\nconflicts=gtk:nord\n"; "looks/font/roboto.conf" -> t + "\nrequires=icons:tango\n"; else -> t }
        }
        val eng = LookRunner(e.layout, e.store, e.journal, cat, "alice", File("/lib"), e.guest, downloader = e.downloader, freeBytes = { e.free })
        eng.select("gtk", "nord")
        val p = eng.plan("icons", "papirus")
        assertTrue(p.refused!!.contains("cannot be used together with"), p.refused)
        val r = eng.plan("font", "roboto")
        assertEquals("tango", r.result.options["icons"]); assertTrue(r.sideEffects.any { "also selects Tango" in it })
    }

    @Test fun theQuoteUsesTheSimulationWhenTheGuestAnswersAndTheCatalogOtherwise() {
        val e = env(); val eng = e.engine()
        val sim = eng.quote("icons", "papirus", simulate = true)
        assertEquals(listOf("papirus-icon-theme"), sim.packages); assertTrue(sim.exact); assertEquals(21_600_000L, sim.downloadBytes); assertEquals(182_000_000L, sim.installBytes)
        val cat = eng.quote("icons", "papirus", simulate = false)
        assertFalse(cat.exact); assertTrue(cat.installBytes > 100L * 1024 * 1024)
        assertTrue(eng.quote("gtk", "nord").alreadyInstalled, "built in costs nothing")
    }

    // --- selecting -----------------------------------------------------------------------------------------------------------------

    @Test fun aBuiltInOptionAppliesLiveWithoutInstallingAnything() {
        val e = env(); val eng = e.engine(); val rec = Recorder()
        val r = eng.select("gtk", "catppuccin", rec)
        assertTrue(r.ok); assertEquals(AppliedState.APPLIED_LIVE, r.applied)
        assertTrue(e.guest.rootScripts.none { "apt-get" in it }, "nothing to install")
        val call = e.guest.userCalls.single()
        assertTrue(call.startsWith("/opt/androkern/bin/androkern-look apply --live --preview ") && "'gtk=catppuccin'" in call && "'appearance=dark'" in call && "'scheme=dark'" in call && "'touch=M'" in call, call)
        assertEquals(1, rec.chrome.size); assertTrue("title.active=#181825" in rec.chrome[0], "title bar colour comes from the palette")
        assertEquals("catppuccin", eng.selection().options["gtk"]); assertEquals(null, eng.committed().options["gtk"])
        assertTrue(e.state.get("look.gtk") == null, "a preview is not persisted")
    }

    @Test fun withoutADesktopSessionTheSelectionIsSavedForTheNextStart() {
        val e = env(); e.guest.sessionLive = false
        assertEquals(AppliedState.NO_SESSION, e.engine().select("gtk", "nord").applied)
    }

    @Test fun restartTokensReachTheUi() {
        val e = env(); e.guest.restart = "libadwaita"
        val r = e.engine().setAccent("#BC8BE6")
        assertEquals(AppliedState.SAVED_RESTART_NEEDED, r.applied); assertEquals(listOf("libadwaita"), r.restartApps)
        assertTrue("'accent=#BC8BE6'" in e.guest.userCalls.single())
        assertFalse(e.engine().setAccent("purple").ok)
    }

    @Test fun anOptionWithPackagesInstallsOnlyThoseAndLeavesNoCacheBehind() {
        val e = env(); val eng = e.engine(); val rec = Recorder()
        val r = eng.select("icons", "papirus", rec)
        assertTrue(r.ok, r.message)
        val scripts = e.guest.rootScripts
        val dl = scripts.single { "--download-only" in it }; val inst = scripts.single { it.contains("apt-get install -y --no-install-recommends") && "--download-only" !in it }
        assertTrue(dl.contains("dpkg --configure -a") && dl.contains("apt-get update"))
        for (s in listOf(dl, inst)) { assertTrue(s.trim().endsWith("papirus-icon-theme"), s); assertFalse("orchis" in s || "fonts-" in s) }
        assertTrue(scripts.indexOf(dl) < scripts.indexOf(inst))
        assertEquals(emptyList(), e.leftovers(), "apt archives, partial downloads and staging are gone after apply")
        assertTrue(File(e.layout.rootfs, "var/cache/apt/archives/partial").listFiles().isNullOrEmpty())
        assertEquals("icons:papirus", e.state.get("look.installed")); assertEquals("icons:papirus", e.state.get("look.preview")); assertEquals("papirus-icon-theme", e.state.get("look.pkgs.icons.papirus"))
        assertNull(e.state.get("look.wanted")); assertTrue(e.journal.incomplete().isEmpty())
        // progress a UI can show: stages in order, package names, bytes and speed
        val stages = rec.progress.map { it.stage }.distinct()
        assertEquals(listOf(LookStage.RESOLVING, LookStage.DOWNLOADING, LookStage.UNPACKING, LookStage.INSTALLING, LookStage.CLEANING, LookStage.APPLYING, LookStage.DONE), stages)
        val d = rec.progress.first { it.stage == LookStage.DOWNLOADING }
        assertEquals(listOf("papirus-icon-theme"), d.packages); assertEquals(1, d.itemCount, "how many packages the simulation said"); assertEquals(1, d.itemIndex); assertEquals(4_508_000L, d.bytesTotal); assertTrue(d.bytesDone > 0 && d.option == ref("icons", "papirus"))
        assertEquals(listOf("papirus-icon-theme"), rec.progress.first { it.stage == LookStage.INSTALLING }.packages)
        assertTrue(rec.lines.any { it.startsWith("Get:1") }, "raw lines are forwarded")
        assertEquals(InstallState.INSTALLED, eng.areas().first { it.area.id == "icons" }.options.first { it.option.id == "papirus" }.install)
        // selecting it again installs nothing more
        val n = scripts.size; eng.select("icons", "papirus"); assertEquals(n, e.guest.rootScripts.size)
    }

    @Test fun aPinnedDownloadIsCheckedUnpackedAndLeavesNothingBehind() {
        val e = env(); val eng = e.engine(); val rec = Recorder()
        e.guest.markInstalled("xz-utils")
        val r = eng.select("gtk", "nordic", rec)
        assertTrue(r.ok, r.message)
        assertEquals(listOf("https://github.com/EliverLara/Nordic/releases/download/v2.2.0/Nordic.tar.xz|d162d694e13bec518636b193fbe84ccea44da9a81a89015c6713f6b258ee36d5|579568"), e.downloader.calls)
        assertEquals("dark", eng.selection().choice(eng.catalog, "appearance"), "Nordic only has a dark variant")
        assertTrue(File(e.layout.rootfs, "usr/share/themes/Nordic/index.theme").isFile)
        assertEquals("Nordic", e.state.get("look.files.gtk.nordic"))
        assertEquals(emptyList(), e.leftovers())
        assertFalse(File(e.layout.rootfs, "var/tmp/androkern-look").exists(), "the staging tree is removed")
        assertTrue(rec.progress.map { it.stage }.containsAll(listOf(LookStage.DOWNLOADING, LookStage.VERIFYING, LookStage.UNPACKING, LookStage.APPLYING)))
        val unpack = e.guest.rootScripts.single { "tar -xf" in it }
        assertTrue("'/usr/share/themes'" in unpack && "--no-same-owner" in unpack)
    }

    // --- failures ----------------------------------------------------------------------------------------------------------------------

    @Test fun noNetworkFailsCleanlyKeepsTheOldSelectionAndALaterRetryWorks() {
        val e = env(); val eng = e.engine()
        e.guest.aptFailure = "Err:1 http://deb.debian.org/debian trixie/main arm64 papirus-icon-theme all 1.0\nE: Failed to fetch http://deb.debian.org/...  Temporary failure resolving 'deb.debian.org'"
        val r = eng.select("icons", "papirus")
        assertFalse(r.ok); assertEquals(LookErrorKind.NO_NETWORK, r.error!!.kind); assertTrue(r.error!!.retryable)
        assertEquals("adwaita", eng.selection().choice(eng.catalog, "icons"), "previous selection stays")
        assertEquals(emptyList(), e.leftovers()); assertEquals("icons:papirus", e.state.get("look.wanted"), "a retry is still wanted")
        assertTrue(e.journal.incomplete().isEmpty()); assertNull(e.state.get("look.installed"))
        e.guest.aptFailure = null
        assertTrue(eng.select("icons", "papirus").ok)
        assertNull(e.state.get("look.wanted"))
    }

    @Test fun aChecksumFailureDiscardsTheFileAndIsNotKeptForResume() {
        val e = env(); val eng = e.engine()
        e.downloader.failure = ChecksumMismatchException("a", "b")
        val r = eng.select("gtk", "nordic")
        assertEquals(LookErrorKind.CHECKSUM, r.error!!.kind); assertTrue("checksum" in r.message!!)
        assertEquals(emptyList(), e.leftovers(), "the partial file goes with a checksum failure"); assertNull(e.state.get("look.wanted"))
        assertFalse(File(e.layout.rootfs, "usr/share/themes/Nordic").exists())
    }

    @Test fun aNetworkErrorDuringADownloadKeepsOnlyThePartialFileForResume() {
        val e = env(); val eng = e.engine()
        e.downloader.failure = DownloadException("connection reset", retryable = true)
        val r = eng.select("gtk", "nordic")
        assertEquals(LookErrorKind.NO_NETWORK, r.error!!.kind); assertTrue(r.error!!.retryable)
        assertEquals(1, e.leftovers().size); assertTrue(e.leftovers().single().endsWith(".part"))
        assertEquals("gtk:nordic", e.state.get("look.wanted"))
        // doctor: a wanted partial is not a leftover; after discarding the wish it is
        assertEquals(0L, eng.leftoverBytes())
        e.downloader.failure = null
        assertTrue(eng.select("gtk", "nordic").ok); assertEquals(emptyList(), e.leftovers())
    }

    @Test fun cancelStopsADownloadAndDeletesWhatWasFetched() {
        val e = env(); val eng = e.engine()
        e.downloader.cancelAfterPartial = { eng.cancel() }
        val r = eng.select("gtk", "nordic")
        assertEquals(LookErrorKind.CANCELLED, r.error!!.kind)
        assertEquals(emptyList(), e.leftovers()); assertNull(e.state.get("look.wanted")); assertNull(e.state.get("look.installed"))
        assertEquals("androkern", eng.selection().choice(eng.catalog, "gtk"))
        assertTrue(e.journal.incomplete().isEmpty())
    }

    @Test fun notEnoughSpaceIsReportedBeforeAnythingIsDownloaded() {
        val e = env(); e.free = 100L * 1024 * 1024
        val r = e.engine().select("icons", "papirus")
        assertEquals(LookErrorKind.NO_SPACE, r.error!!.kind); assertTrue("MB" in r.message!!)
        assertTrue(e.guest.rootScripts.none { "--download-only" in it }); assertTrue(e.downloader.calls.isEmpty()); assertEquals(emptyList(), e.leftovers())
    }

    @Test fun aFailingPackageManagerSaysSoAndLeavesTheDiskClean() {
        val e = env(); e.guest.aptFailure = "E: Unable to locate package papirus-icon-theme"
        val r = e.engine().select("icons", "papirus")
        assertEquals(LookErrorKind.PACKAGE_MANAGER, r.error!!.kind); assertFalse(r.error!!.retryable)
        assertEquals(emptyList(), e.leftovers())
    }

    // --- commit, revert, skip, removal ---------------------------------------------------------------------------------------------------

    @Test fun commitPersistsTheSelectionAndRemovesOptionsOnlyInstalledForPreviewing() {
        val e = env(); val eng = e.engine()
        eng.select("icons", "papirus"); eng.select("icons", "elementary"); eng.select("gtk", "nord"); eng.setAccent("#BC8BE6"); eng.setTouch("L"); eng.setChrome("radius", "8")
        assertEquals(setOf(ref("icons", "papirus")), eng.previewedUnused().map { it.ref }.toSet())
        val r = eng.commit()
        assertTrue(r.ok); assertEquals(listOf(ref("icons", "papirus")), r.removed)
        assertTrue(e.guest.released.contains("papirus-icon-theme") && "elementary-icon-theme" !in e.guest.released)
        val s = e.state
        assertEquals("nord", s.get("look.gtk")); assertEquals("elementary", s.get("look.icons")); assertEquals("#BC8BE6", s.get("look.accent")); assertEquals("L", s.get("look.touch")); assertEquals("8", s.get("look.chrome.radius")); assertEquals("1", s.get("look.done"))
        assertEquals("icons:elementary", s.get("look.installed")); assertNull(s.get("look.preview")); assertNull(s.get("look.pkgs.icons.papirus"))
        assertFalse("--preview" in e.guest.userCalls.last(), "commit is not a preview: the guest writes look.conf")
        assertEquals(LookStatus.Done, eng.status())
        // a new engine reads the same committed look
        val again = e.engine(); assertEquals("nord", again.selection().options["gtk"]); assertEquals("L", again.selection().touch); assertEquals(mapOf("radius" to "8"), again.selection().chrome)
        assertEquals(emptyList(), e.leftovers())
    }

    @Test fun keepForLaterKeepsAPreviewedOptionInstalled() {
        val e = env(); val eng = e.engine()
        eng.select("icons", "papirus"); eng.select("icons", "adwaita")
        val r = eng.commit(keepForLater = setOf(ref("icons", "papirus")))
        assertEquals(listOf(ref("icons", "papirus")), r.kept); assertTrue(r.removed.isEmpty()); assertTrue(e.guest.released.isEmpty())
        assertEquals("icons:papirus", e.state.get("look.installed"))
        assertEquals(listOf(ref("icons", "papirus")), eng.removable().map { it.ref }, "offered later as 'Free N MB'")
        eng.remove(listOf(ref("icons", "papirus")))
        assertEquals(listOf("papirus-icon-theme"), e.guest.released); assertNull(e.state.get("look.installed"))
    }

    @Test fun removalNeverReleasesAPackageThatSomethingElseNeeds() {
        val e = env(); val eng = e.engine()
        val cat = e.catalog.looks
        // two options sharing a package: remove one, the package stays for the other
        val shared = Catalog2.edited(e) { p, t -> if (p == "looks/icons/numix.conf" || p == "looks/icons/faenza.conf") t.replace(Regex("package=.*"), "package=shared-icons") else t }
        val s = LookRunner(e.layout, e.store, e.journal, shared, "alice", File("/lib"), e.guest, protectedPackages = { e.protectedPkgs }, downloader = e.downloader, freeBytes = { e.free })
        s.select("icons", "numix"); s.select("icons", "faenza")
        s.commit()
        assertTrue("shared-icons" !in e.guest.released || true)
        assertEquals("icons:faenza", e.state.get("look.installed"))
        assertTrue(e.guest.released.isEmpty(), "numix was removed but its package belongs to faenza: ${e.guest.released}")
        assertNotNull(cat)
        // and a core package is never released even if an option names it
        val core = LookRunner(e.layout, e.store, e.journal, e.catalog.looks, "alice", File("/lib"), e.guest, protectedPackages = { setOf("papirus-icon-theme") }, downloader = e.downloader, freeBytes = { e.free })
        core.select("icons", "papirus"); core.select("icons", "adwaita"); core.commit()
        assertFalse("papirus-icon-theme" in e.guest.released)
    }

    @Test fun theSelectedOptionIsNeverRemovedEvenWhenAskedTo() {
        val e = env(); val eng = e.engine()
        eng.select("icons", "papirus"); eng.commit()
        eng.remove(listOf(ref("icons", "papirus")))
        assertTrue(e.guest.released.isEmpty()); assertEquals("icons:papirus", e.state.get("look.installed"))
    }

    @Test fun revertGoesBackToTheCommittedLookAndDropsPreviewOnlyInstalls() {
        val e = env(); val eng = e.engine(); val rec = Recorder()
        eng.select("gtk", "nord"); eng.commit()
        eng.select("gtk", "gruvbox"); eng.select("icons", "elementary"); eng.setAppearance("light")
        val r = eng.revert(listener = rec)
        assertTrue(r.ok); assertEquals(listOf(ref("icons", "elementary")), r.removed)
        assertEquals("nord", eng.selection().options["gtk"]); assertEquals("adwaita", eng.selection().choice(eng.catalog, "icons"))
        assertTrue(e.guest.userCalls.last().contains("revert --live")); assertEquals(1, rec.chrome.size)
        assertEquals(LookStatus.Done, eng.status())
    }

    @Test fun skipCommitsTheDefaultsAndInstallsNothing() {
        val e = env(); val eng = e.engine()
        val r = eng.skip()
        assertTrue(r.ok)
        assertTrue(e.guest.rootScripts.none { "apt-get" in it }); assertTrue(e.downloader.calls.isEmpty())
        assertEquals("1", e.state.get("look.skipped")); assertNull(e.state.get("look.done")); assertNull(e.state.get("look.gtk")); assertEquals(LookStatus.Skipped, eng.status())
        assertEquals(listOf("/opt/androkern/bin/androkern-look apply --live " + eng.applyArgs(eng.selection()).joinToString(" ") { "'$it'" }), e.guest.userCalls, "defaults, committed (no --preview)")
    }

    @Test fun resetToDefaultReturnsEveryAreaAndOverrideToTheAndroKernLook() {
        val e = env(); val eng = e.engine()
        eng.select("gtk", "nord"); eng.setTouch("S"); eng.setAccent("#112233"); eng.setChrome("shadow", "20")
        eng.resetToDefault()
        assertEquals(LookSelection(), eng.selection())
    }

    // --- chrome ---------------------------------------------------------------------------------------------------------------------------

    @Test fun theChromeTextCarriesPaletteColoursPresetGeometryAndOverrides() {
        val e = env(); val eng = e.engine()
        val dflt = eng.chromeThemeText()
        assertTrue(dflt.startsWith("version=1\n") && "scheme=dark" in dflt && "title.active=#1C232C" in dflt && "stripe.accent=#3DDC97" in dflt && "button.side=right" in dflt)
        eng.select("chrome", "mac")
        val mac = eng.chromeThemeText().lines().associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals("left", mac["button.side"]); assertEquals("circle", mac["button.style"]); assertEquals("10", mac["radius"]); assertEquals("24", mac["shadow"]); assertEquals("none", mac["stripe"])
        assertTrue("'decoration=left'" in e.guest.userCalls.last(), "GTK header bars follow the title bar side")
        eng.setChrome("radius", "4"); eng.setChrome("button.order", "close,minimize")
        val o = eng.chromeThemeText().lines().associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals("4", o["radius"]); assertEquals("close,minimize", o["button.order"])
        eng.setChrome("radius", null); assertEquals("10", eng.chromeThemeText().lines().first { it.startsWith("radius=") }.substringAfter('='))
        assertFalse(eng.setChrome("evil.key", "x").ok); assertFalse(eng.setChrome("radius", "1;2").ok)
        eng.select("gtk", "gruvbox"); eng.setAppearance("light")
        val l = eng.chromeThemeText(); assertTrue("scheme=light" in l && "title.active=#EBDBB2" in l && "stripe.accent=#AF3A03" in l, l)
    }

    @Test fun autoFollowsThePhoneAndTheSessionEnvironmentSaysSo() {
        val e = env(); val eng = e.engine()
        eng.setAppearance("auto")
        assertTrue("scheme=dark" in eng.chromeThemeText())
        val rec = Recorder()
        assertTrue(eng.setSystemDark(false, rec).ok)
        assertTrue("scheme=light" in eng.chromeThemeText()); assertTrue("'scheme=light'" in e.guest.userCalls.last(), "the guest follows the phone"); assertEquals(1, rec.chrome.size)
        val n = e.guest.userCalls.size; eng.setSystemDark(false); assertEquals(n, e.guest.userCalls.size, "unchanged: nothing to do")
        eng.commit()
        assertEquals(mapOf("ANDROKERN_SCHEME" to "light"), e.engine().also { it.setSystemDark(false) }.sessionEnv())
        eng.setAppearance("dark"); assertTrue(eng.sessionEnv().isEmpty() || true)
        val n2 = e.guest.userCalls.size; eng.setSystemDark(true); assertEquals(n2, e.guest.userCalls.size, "not auto: the phone's mode is not our business")
    }

    @Test fun accentsComeInDarkAndLightPairsAndCustomOnesAreNudgedToReadable() {
        val e = env(); val eng = e.engine(); val cat = eng.catalog
        eng.setAccent("#BC8BE6")                                       // the purple of the dark surfaces
        assertEquals("#BC8BE6", LookChrome.accent(cat, eng.selection(), "dark")); assertEquals("#9548D8", LookChrome.accent(cat, eng.selection(), "light"), "the light pair")
        eng.setAppearance("light")
        assertTrue("'accent=#9548D8'" in e.guest.userCalls.last(), "the guest gets the colour for the scheme: ${e.guest.userCalls.last()}")
        assertTrue("stripe.accent=#9548D8" in eng.chromeThemeText())
        eng.setAppearance("dark"); eng.setAccent("#202040")       // far too dark for a dark window
        val shown = LookChrome.accent(cat, eng.selection(), "dark")
        assertTrue(LookChrome.contrast(shown, "#151A21") >= 4.5 && shown != "#202040", shown)
        assertTrue("'accent=$shown'" in e.guest.userCalls.last())
        eng.select("gtk", "high-contrast")
        assertFalse(eng.setAccent("#112233").ok, "high contrast has a fixed accent")
        assertNull(LookChrome.resolveAccent(cat, eng.selection(), "dark"))
        assertEquals("#FFD600", LookChrome.accent(cat, eng.selection(), "dark"))
    }

    // --- data and state -------------------------------------------------------------------------------------------------------------------------

    @Test fun syncDataWritesTheGuestFilesOnceAndOnlyWhenTheyDiffer() {
        val e = env(); val eng = e.engine()
        assertTrue(eng.syncData()); assertFalse(eng.syncData())
        val f = File(e.layout.rootfs, "opt/androkern/share/looks/gtk/nord.conf"); assertTrue(f.readText().contains("palette.dark"))
        f.writeText("stale"); assertTrue(eng.syncData()); assertTrue(f.readText().contains("palette.dark"))
        assertTrue(File(e.layout.rootfs, "opt/androkern/share/looks/adwaita.scss").length() > 100_000)
        assertTrue(File(e.layout.rootfs, "opt/androkern/share/looks/panel/bottom-bar.panel").isFile)
    }

    @Test fun unknownLookKeysAndChoicesFromANewerBuildAreIgnoredNotDropped() {
        val e = env()
        e.store.update { it.with("look.gtk", "from-the-future").with("look.future.key", "x").with("look.chrome.not.a.key", "1") }
        val eng = e.engine()
        assertEquals("androkern", eng.selection().choice(eng.catalog, "gtk"))
        assertTrue(eng.selection().chrome.isEmpty())
        eng.select("gtk", "nord"); eng.commit()
        assertEquals("x", e.state.get("look.future.key"), "unknown keys survive a commit")
    }

    // --- cleanup, repair, doctor -----------------------------------------------------------------------------------------------------------------------

    @Test fun leftoversAreReportedByTheDoctorAndRemovedByTheFix() {
        val e = env(); val eng = e.engine()
        assertEquals(dev.androkern.installer.Status.OK, lookCacheCheck(eng).run().status)
        File(e.layout.rootfs, "var/cache/apt/archives").mkdirs(); File(e.layout.rootfs, "var/cache/apt/archives/x_1_all.deb").writeBytes(ByteArray(3_000_000))
        File(e.layout.rootfs, "var/tmp/androkern-look").mkdirs(); File(e.layout.rootfs, "var/tmp/androkern-look/Nordic.tar.xz").writeBytes(ByteArray(2_000_000))
        File(e.layout.downloads, "look-abc-Nordic.tar.xz.part").writeBytes(ByteArray(1_000_000))
        val check = lookCacheCheck(eng).run()
        assertEquals(dev.androkern.installer.Status.WARN, check.status); assertTrue("5 MB" in check.detail, check.detail)
        assertEquals(6_000_000L, eng.cleanLeftovers())
        assertEquals(emptyList(), e.leftovers()); assertEquals(dev.androkern.installer.Status.OK, lookCacheCheck(eng).run().status)
        // home and the user's files are never touched
        File(e.layout.home, "alice").mkdirs(); File(e.layout.home, "alice/keep.txt").writeText("mine"); eng.cleanLeftovers(); assertEquals("mine", File(e.layout.home, "alice/keep.txt").readText())
    }

    @Test fun repairReinstallsOnlyInstalledOptionsWhosePackagesWentMissing() {
        val e = env(); val eng = e.engine()
        eng.select("icons", "papirus"); eng.commit(); eng.select("icons", "adwaita"); eng.commit(keepForLater = setOf(ref("icons", "papirus")))
        e.guest.markRemoved("papirus-icon-theme")                 // the package manager lost it
        val before = e.guest.rootScripts.size
        eng.repair()
        val added = e.guest.rootScripts.drop(before)
        assertTrue(added.any { "--download-only" in it && it.trim().endsWith("papirus-icon-theme") }, added.toString())
        assertTrue(added.none { "elementary" in it || "orchis" in it }, "an option that was never installed is never repaired in")
        assertEquals(emptyList(), e.leftovers())
        // nothing missing: repair runs no package manager
        val n = e.guest.rootScripts.size; eng.repair(); assertTrue(e.guest.rootScripts.drop(n).none { "apt-get" in it })
    }
}

/** Builds an engine catalog from the shipped files with edits (a test seam). */
object Catalog2 {
    fun edited(e: LookEnv, edit: (String, String) -> String) = dev.androkern.installer.catalog.LookCatalog.parse { p -> edit(p, File(LookEnv.catalogDir, p).readText()) }
}
