package dev.androkern.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSettingTest {
    @Test fun darkIsTheDefaultForMissingOrUnknownValues() {
        assertEquals(ThemeSetting.DARK, ThemeSetting.fromKey(null))
        assertEquals(ThemeSetting.DARK, ThemeSetting.fromKey("purple"))
    }

    @Test fun keysRoundTrip() {
        for (t in ThemeSetting.values()) assertEquals(t, ThemeSetting.fromKey(t.key))
    }

    @Test fun darkAndLightIgnoreTheSystemAndSystemFollowsIt() {
        assertTrue(ThemeSetting.DARK.isDark(false)); assertTrue(ThemeSetting.DARK.isDark(true))
        assertFalse(ThemeSetting.LIGHT.isDark(true)); assertFalse(ThemeSetting.LIGHT.isDark(false))
        assertTrue(ThemeSetting.SYSTEM.isDark(true)); assertFalse(ThemeSetting.SYSTEM.isDark(false))
    }
}
