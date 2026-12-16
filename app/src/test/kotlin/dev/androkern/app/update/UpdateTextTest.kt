package dev.androkern.app.update

import dev.androkern.app.ui.StageState
import dev.androkern.installer.update.Channel
import dev.androkern.installer.update.FailReason
import dev.androkern.installer.update.ReleaseManifest
import dev.androkern.installer.update.UpdateState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateTextTest {
    private val m = ReleaseManifest(1, "dev.androkern.app", "0.2.0", 2, 1, Channel.STABLE, "", "a.apk", "0".repeat(64), 28_000_000, "1".repeat(64))

    @Test fun bulletsDropMarkersAndHeadings() {
        assertEquals(listOf("Terminal tabs", "Faster start", "Fixes"), UpdateText.bullets("## What's new\n- Terminal tabs\n* Faster start\n\n\u2022 Fixes\n"))
        assertEquals(2, UpdateText.bullets("a\nb\nc", max = 2).size); assertTrue(UpdateText.bullets("").isEmpty())
    }

    @Test fun sizeAndHash() {
        assertEquals("28 MB", UpdateText.size(28_000_000)); assertEquals("512 KB", UpdateText.size(512_000))
        val e = "9c1f" + "0".repeat(56) + "e07a"; val g = "41b8" + "0".repeat(56) + "2d5c"
        assertEquals("expected 9c1f\u2026e07a \u00b7 got 41b8\u20262d5c", UpdateText.hashDetail("sha256 mismatch: expected $e, got $g"))
        assertNull(UpdateText.hashDetail("file changed after verification"))
    }

    @Test fun failuresMapToTheDesignScreens() {
        assertEquals(UpdateText.Kind.Verification, UpdateText.failure(FailReason.BAD_HASH).kind)
        assertEquals("Signed by a different key", UpdateText.failure(FailReason.WRONG_CERT).title)
        assertEquals(UpdateText.Kind.Waiting, UpdateText.failure(FailReason.OFFLINE).kind)
        assertTrue("63%" in UpdateText.failure(FailReason.DOWNLOAD_INTERRUPTED, pausedPercent = 63).body)
        for (r in FailReason.entries) assertNotNull(UpdateText.failure(r, "d").title)
    }

    @Test fun stagesFollowTheState() {
        assertNull(UpdateText.stages(UpdateState.Idle)); assertNull(UpdateText.stages(UpdateState.Available(m)))
        assertEquals(listOf(StageState.Active, StageState.Pending, StageState.Pending, StageState.Pending), UpdateText.stages(UpdateState.Downloading(m, 5, 10))!!.map { it.state })
        assertEquals(listOf(StageState.Done, StageState.Active, StageState.Pending, StageState.Pending), UpdateText.stages(UpdateState.Verifying(m))!!.map { it.state })
        assertEquals(List(4) { StageState.Done }, UpdateText.stages(UpdateState.Ready(m))!!.map { it.state })
    }
}
