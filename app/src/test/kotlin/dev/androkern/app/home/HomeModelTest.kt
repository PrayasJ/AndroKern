package dev.androkern.app.home

import dev.androkern.app.ui.ThemeSetting
import dev.androkern.installer.CheckResult
import dev.androkern.installer.Report
import dev.androkern.installer.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeModelTest {
    private fun report(ok: Int, warn: Int = 0, fail: Int = 0) = Report(
        List(ok) { CheckResult("ok$it", Status.OK, "") } + List(warn) { CheckResult("w$it", Status.WARN, "") } + List(fail) { CheckResult("f$it", Status.FAIL, "") },
    )

    @Test fun railOnlyInWideLandscape() {
        assertTrue(useRail(1280, 800))
        assertFalse(useRail(800, 1280))   // portrait tablet: bottom bar, one column
        assertFalse(useRail(360, 800))
        assertFalse(useRail(540, 360))    // landscape but under 600 dp
        assertTrue(isRoomy(800)); assertFalse(isRoomy(599))
    }

    @Test fun doctorSummaryMatchesTheBoard() {
        assertEquals("7 passed · 1 warning", doctorSummary(report(7, 1)))
        assertEquals("8 passed", doctorSummary(report(8)))
        assertEquals("5 passed · 2 warnings · 1 failed", doctorSummary(report(5, 2, 1)))
    }

    @Test fun doctorHeadlineNamesTheWorstResult() {
        assertEquals("Doctor: all checks passed", doctorHeadline(report(8)))
        assertEquals("Doctor: 1 warning", doctorHeadline(report(7, 1)))
        assertEquals("Doctor: 2 problems found", doctorHeadline(report(3, 1, 2)))
    }

    @Test fun sizesAreHumanReadable() {
        assertEquals("84 MB", humanSize(84L shl 20))
        assertEquals("2.3 GB", humanSize((2.3 * (1L shl 30)).toLong()))
        assertEquals("512 KB", humanSize(512L shl 10))
    }

    @Test fun storageLayersAreInUpdateOrderAndOnlyFilesAreKept() {
        val l = storageLayers("alice", "13", 148, 612, 84)
        assertEquals(listOf("Runtime", "Root filesystem", "Your files"), l.map { it.name })
        assertEquals(listOf(false, false, true), l.map { it.kept })
        assertEquals("/home/alice, kept outside the system layer", l[2].what)
        assertEquals("kept on update", l[2].note)
        assertEquals("Debian 13 and installed packages", l[1].what)
    }

    @Test fun appearanceCopy() {
        assertTrue(appearanceNote(ThemeSetting.DARK, true).startsWith("Dark is the default."))
        assertEquals("Android is set to dark right now, so the app is dark.", appearanceNote(ThemeSetting.SYSTEM, true))
        assertEquals("Android is set to light right now, so the app is light.", appearanceNote(ThemeSetting.SYSTEM, false))
        for (t in ThemeSetting.values()) assertTrue(appearanceBlurb(t).isNotBlank())
    }

    @Test fun settingsStartWithAppearanceAndEveryRowHasASummary() {
        assertEquals(SettingsCategory.Appearance, SettingsCategory.values().first())
        val r = report(7, 1)
        for (c in SettingsCategory.values()) assertTrue(c.name, settingsSubtitle(c, ThemeSetting.DARK, r, "0.1.0").isNotBlank())
        assertEquals("7 passed · 1 warning", settingsSubtitle(SettingsCategory.Doctor, ThemeSetting.DARK, r, "0.1.0"))
        assertEquals("Version 0.1.0 · GPL-3.0", settingsSubtitle(SettingsCategory.About, ThemeSetting.DARK, r, "0.1.0"))
        assertEquals("Follow system", settingsSubtitle(SettingsCategory.Appearance, ThemeSetting.SYSTEM, r, "0.1.0"))
    }

    @Test fun previewKeepsTheLastNonBlankLinesAndTruncates() {
        assertEquals(listOf("❯ make -j8", "[ 62%] Building main.o"), transcriptPreview("old\n\n❯ make -j8\n[ 62%] Building main.o   \n\n\n"))
        assertEquals(emptyList<String>(), transcriptPreview(null))
        assertEquals(10, transcriptPreview("x".repeat(200), maxWidth = 10).single().length)
    }

    @Test fun labelsAndFooter() {
        assertEquals("+ New", newSessionLabel(false)); assertEquals("+ New session", newSessionLabel(true))
        assertEquals("v0.1.0 · schema 1", railFooter("0.1.0", 1))
    }

    @Test fun systemsListHasDebianInstalledAndOthersPlanned() {
        val s = systemsList("13")
        assertEquals("Debian 13", s[0].name); assertTrue(s[0].installed)
        assertTrue(s.drop(1).none { it.installed })
        assertEquals(listOf("Ubuntu", "Arch Linux", "Fedora"), s.drop(1).map { it.name })
    }
}
