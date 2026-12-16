package dev.androkern.app.setup.look

import dev.androkern.installer.catalog.OptionRef
import dev.androkern.installer.look.LookError
import dev.androkern.installer.look.LookErrorKind
import dev.androkern.installer.look.LookProgress
import dev.androkern.installer.look.LookStage
import dev.androkern.installer.look.SizeQuote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookAdapterModelTest {
    @Test fun everyEngineStageHasAUiStageOfTheSameName() {
        for (s in LookStage.values()) assertEquals(s.name, LookAdapterModel.stage(s).name)
        assertEquals(LookStage.values().size, FetchStage.values().size)
    }

    @Test fun progressKeepsEveryField() {
        val p = LookProgress(OptionRef("gtk", "orchis"), LookStage.DOWNLOADING, "x", 4_100_000, 21_600_000, 3_200_000, 3, 7, listOf("orchis-gtk-theme"))
        val f = LookAdapterModel.progress(p)
        assertEquals(FetchStage.DOWNLOADING, f.stage); assertEquals(4_100_000, f.bytesDone); assertEquals(21_600_000, f.bytesTotal)
        assertEquals(3_200_000, f.bytesPerSec); assertEquals(3, f.itemIndex); assertEquals(7, f.itemCount); assertEquals(listOf("orchis-gtk-theme"), f.packages)
        assertEquals("Downloading 3 of 7 'orchis-gtk-theme'", f.stageLine); assertEquals("4.1 of 21.6 MB at 3.2 MB/s", f.transferLine)
    }

    @Test fun errorKindsMapAndKeepTheRetryFlag() {
        assertEquals(FetchErrorKind.NO_NETWORK, LookAdapterModel.error(LookError(LookErrorKind.NO_NETWORK, "offline", true)).kind)
        assertEquals(FetchErrorKind.CHECKSUM, LookAdapterModel.error(LookError(LookErrorKind.CHECKSUM, "bad", true)).kind)
        assertEquals(FetchErrorKind.CANCELLED, LookAdapterModel.error(LookError(LookErrorKind.CANCELLED, "stop", true)).kind)
        val pm = LookAdapterModel.error(LookError(LookErrorKind.PACKAGE_MANAGER, "dpkg said no", true))
        assertEquals(FetchErrorKind.OTHER, pm.kind); assertEquals("dpkg said no", pm.text); assertTrue(pm.retryable)
        assertFalse(LookAdapterModel.error(LookError(LookErrorKind.REFUSED, "conflict", true)).retryable, "a refusal does not get better by retrying")
        assertFalse(LookAdapterModel.error(LookError(LookErrorKind.OTHER, "no", false)).retryable)
        assertEquals("That did not work.", LookAdapterModel.error(null).text)
        assertEquals("Fallback", LookAdapterModel.error(LookError(LookErrorKind.GUEST, "", true), "Fallback").text)
    }

    @Test fun noSpaceNumbersAreReadFromTheEnginesSentence() {
        val e = LookAdapterModel.error(LookError(LookErrorKind.NO_SPACE, "Not enough free storage: about 387 MB needed, 150 MB free.", true))
        assertEquals(387, e.needMb); assertEquals(150, e.freeMb)
        assertEquals("Not enough space: needs 387 MB, 150 MB free.", e.text)
        val unknown = LookAdapterModel.error(LookError(LookErrorKind.NO_SPACE, "The disk is full.", true))
        assertNull(unknown.needMb); assertEquals("Not enough space. The disk is full.", unknown.text)
    }

    @Test fun megabytesRoundUpSoSmallDownloadsAreNotZero() {
        assertEquals(0, LookAdapterModel.mb(0)); assertEquals(1, LookAdapterModel.mb(200_000)); assertEquals(1, LookAdapterModel.mb(1_000_000)); assertEquals(2, LookAdapterModel.mb(1_000_001))
    }

    @Test fun quoteBecomesASizeAndInstalledCostsNothing() {
        assertEquals(Size(22, 183), LookAdapterModel.size(SizeQuote(21_700_000, 182_300_000, true, listOf("papirus-icon-theme"), false)))
        assertEquals(Size.ZERO, LookAdapterModel.size(SizeQuote(21_700_000, 182_300_000, true, emptyList(), true)))
    }

    @Test fun cleanupIsWhatTheFetchLeftMinusWhatIsLeft() {
        assertEquals(22, LookAdapterModel.cleanedMb(21_700_000, 0, 5_000_000))
        assertEquals(0, LookAdapterModel.cleanedMb(21_700_000, 21_700_000, 21_700_000), "nothing was removed")
        assertEquals(5, LookAdapterModel.cleanedMb(0, 0, 4_100_000), "no measurement: the downloaded bytes stand in")
        assertEquals(0, LookAdapterModel.cleanedMb(1_000_000, 9_000_000, 0), "never negative")
    }

    @Test fun optionIdsRoundTripToEngineRefs() {
        val ref = OptionRef("gtk", "orchis")
        assertEquals("gtk.orchis", LookAdapterModel.uiId(ref)); assertEquals(ref, LookAdapterModel.ref("gtk.orchis"))
        assertNull(LookAdapterModel.ref("nonsense")); assertNull(LookAdapterModel.ref("gtk."))
        assertEquals(setOf(ref, OptionRef("icons", "papirus")), LookAdapterModel.refs(setOf("gtk.orchis", "icons.papirus", "bad")))
    }

    @Test fun everyCatalogOptionRoundTrips() {
        val d = LookData(RepoCatalog.looks)
        for (o in d.options.values.flatten()) {
            val ref = LookAdapterModel.ref(o.id)!!
            assertEquals(o.area.spec, ref.area); assertEquals(o.key, ref.id)
            assertTrue(RepoCatalog.looks.option(ref) != null, o.id)
        }
    }

    @Test fun restartTokensReadInWords() {
        assertEquals("the accent colour in GTK 4 apps", LookAdapterModel.restartLabel("libadwaita"))
        assertEquals("touch sizes in themed apps", LookAdapterModel.restartLabel("gtk3-css"))
        assertEquals("other", LookAdapterModel.restartLabel("other"))
    }

    // ---------- the studio model with the engine's restart tokens ----------

    @Test fun restartTokensFromAResultShowTheRestartButton() {
        val b = FakeLookBackend(RepoCatalog.looks)
        val m = LookStudioModel(b)
        assertFalse(m.restartNeeded)
        b.needsRestart("libadwaita")
        assertTrue(m.restartNeeded); assertEquals(listOf("the accent colour in GTK 4 apps"), m.restartReasons())
        b.needsRestart("libadwaita", "gtk3-css")
        assertEquals(2, m.restartReasons().size)
        m.restartApps()
        assertEquals(1, b.restarts); assertFalse(m.restartNeeded); assertTrue(m.restartReasons().isEmpty())
        b.needsRestart(); assertFalse(m.restartNeeded, "an empty list is not a restart")
    }

    @Test fun leavingTellsTheBackend() {
        val b = FakeLookBackend(RepoCatalog.looks)
        val m = LookStudioModel(b)
        m.leave(); assertEquals(1, b.left)
    }

    @Test fun theAppsDarkOrLightReachesTheEngine() {
        val b = FakeLookBackend(RepoCatalog.looks)
        val m = LookStudioModel(b)
        m.updateSystemDark(true) // already dark: nothing to say
        m.updateSystemDark(false)
        assertEquals(listOf("dark:false"), b.log); assertFalse(m.systemDark)
    }
}
