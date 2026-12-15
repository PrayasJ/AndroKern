package dev.androkern.app.setup

import dev.androkern.installer.StateStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopScaleTest {
    @Test fun autoFollowsDensityInQuarterStepsWithinOneToThree() {
        assertEquals(2.5, DesktopScale.auto(400))
        assertEquals(2.75, DesktopScale.auto(440))
        assertEquals(1.0, DesktopScale.auto(120))
        assertEquals(1.0, DesktopScale.auto(0))
        assertEquals(3.0, DesktopScale.auto(640))
    }

    @Test fun fixedSettingsIgnoreTheDensity() {
        assertEquals(2.0, DesktopScale.resolve(ScaleSetting.X2, 400))
        assertEquals(3.0, DesktopScale.resolve(ScaleSetting.X3, 160))
        assertEquals(1.0, DesktopScale.resolve(ScaleSetting.X1, 640))
        assertEquals(2.5, DesktopScale.resolve(ScaleSetting.AUTO, 400))
    }

    @Test fun logicalSizeIsThePhysicalSizeOverTheScale() {
        assertEquals(1440 to 920, DesktopScale.logicalSize(2880, 1840, 2.0))
        assertEquals(1152 to 736, DesktopScale.logicalSize(2880, 1840, 2.5))
        assertEquals(960 to 613, DesktopScale.logicalSize(2880, 1840, 3.0))
        assertEquals("1440 x 920", DesktopScale.logicalLabel(2880, 1840, 2.0))
    }

    @Test fun envValueIsAWholeNumberOrADecimal() {
        assertEquals("2", DesktopScale.env(2.0))
        assertEquals("2.5", DesktopScale.env(2.5))
        assertEquals("1", DesktopScale.env(1.0))
    }

    @Test fun unknownKeysMeanAuto() {
        assertEquals(ScaleSetting.AUTO, ScaleSetting.fromKey(null))
        assertEquals(ScaleSetting.AUTO, ScaleSetting.fromKey("4"))
        assertEquals(ScaleSetting.X2, ScaleSetting.fromKey("2"))
    }

    @Test fun theSettingPersistsAndAutoClearsTheKey() {
        val dir = Files.createTempDirectory("androkern-scale").toFile().also { it.deleteOnExit() }
        val store = StateStore(File(dir, "state.json"))
        val s = DesktopSettings(store)
        assertEquals(ScaleSetting.AUTO, s.scale)
        s.scale = ScaleSetting.X2
        assertEquals(ScaleSetting.X2, DesktopSettings(StateStore(File(dir, "state.json"))).scale)
        s.scale = ScaleSetting.AUTO
        assertNull(store.load().get(DesktopSettings.KEY))
    }
}
