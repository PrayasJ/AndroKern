package dev.androkern.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoaderPolicyTest {
    private fun loop(v: HexLoopVariant) = LoaderChoice.Loop(v)

    @Test fun `session start draws on the first launch of the process and chases after`() {
        LoaderPolicy.resetForTest()
        assertTrue(LoaderPolicy.isFirstLaunchInProcess())
        assertFalse(LoaderPolicy.isFirstLaunchInProcess())
        assertEquals(HexLoopVariant.Draw, LoaderPolicy.variant(LoaderContext.SessionStart, firstLaunch = true))
        assertEquals(HexLoopVariant.Chase, LoaderPolicy.variant(LoaderContext.SessionStart, firstLaunch = false))
    }

    @Test fun `desktop pulses while connecting then chases`() {
        assertEquals(HexLoopVariant.Pulse, LoaderPolicy.variant(LoaderContext.DesktopStarting, elapsedMs = 0))
        assertEquals(HexLoopVariant.Pulse, LoaderPolicy.variant(LoaderContext.DesktopStarting, elapsedMs = LoaderPolicy.DESKTOP_PULSE_MS - 1))
        assertEquals(HexLoopVariant.Chase, LoaderPolicy.variant(LoaderContext.DesktopStarting, elapsedMs = LoaderPolicy.DESKTOP_PULSE_MS))
    }

    @Test fun `installs, backups and downloads fill`() {
        for (c in listOf(LoaderContext.BaseInstall, LoaderContext.AddonInstall, LoaderContext.LookInstall, LoaderContext.BackupRestore, LoaderContext.UpdateDownload))
            assertEquals(c.name, HexLoopVariant.Fill, LoaderPolicy.variant(c))
    }

    @Test fun `migrate waiting pulses, generic busy chases`() {
        assertEquals(HexLoopVariant.Pulse, LoaderPolicy.variant(LoaderContext.MigrateConnecting))
        assertEquals(HexLoopVariant.Pulse, LoaderPolicy.variant(LoaderContext.MigrateWaiting))
        assertEquals(HexLoopVariant.Chase, LoaderPolicy.variant(LoaderContext.UpdateCheck))
        assertEquals(HexLoopVariant.Chase, LoaderPolicy.variant(LoaderContext.Generic))
    }

    @Test fun `determinate work shows progress, network wait shows paused`() {
        assertEquals(LoaderChoice.State(HexState.Progress), LoaderPolicy.choose(LoaderContext.BaseInstall, fraction = .4f))
        assertEquals(loop(HexLoopVariant.Fill), LoaderPolicy.choose(LoaderContext.BaseInstall, fraction = null))
        assertEquals(LoaderChoice.State(HexState.Paused), LoaderPolicy.choose(LoaderContext.NetworkWait))
        assertEquals(LoaderChoice.State(HexState.Paused), LoaderPolicy.choose(LoaderContext.NetworkWait, fraction = .5f))
        assertEquals(loop(HexLoopVariant.Pulse), LoaderPolicy.choose(LoaderContext.MigrateConnecting, fraction = .5f))
    }

    @Test fun `every context has a loop and outcomes map to done and failed`() {
        for (c in LoaderContext.values()) LoaderPolicy.variant(c)
        assertEquals(HexState.Done, LoaderPolicy.outcome(true))
        assertEquals(HexState.Failed, LoaderPolicy.outcome(false))
    }
}
