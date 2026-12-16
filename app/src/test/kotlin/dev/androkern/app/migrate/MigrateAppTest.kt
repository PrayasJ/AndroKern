package dev.androkern.app.migrate

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.androkern.installer.migrate.FailCode
import dev.androkern.installer.migrate.Outcome
import dev.androkern.installer.migrate.PairingPayload
import dev.androkern.installer.migrate.RefuseCode
import dev.androkern.installer.migrate.RejectCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MigrateAppTest {
    // ---- discovery model, driven by a fake platform
    @Test fun discoveryListsResolvedPeersOnlyAndDropsLostOnes() {
        val m = NsdModel(ownServiceName = "AndroKern me")
        m.onFound("AndroKern me"); m.onFound("AndroKern Tablet"); m.onFound("AndroKern phone"); m.onFound("other", "_http._tcp.")
        assertEquals(listOf("AndroKern Tablet", "AndroKern phone"), m.pending())
        assertTrue(m.devices.isEmpty(), "not resolved yet")
        m.onResolved("AndroKern phone", "192.168.1.5", 4000, "phone"); m.onResolved("AndroKern Tablet", "192.168.1.6", 4001, null)
        m.onResolved("AndroKern me", "192.168.1.9", 1); m.onResolved("unknown", "1.1.1.1", 1); m.onResolved("AndroKern phone", null, 5)
        assertEquals(listOf("phone", "Tablet"), m.devices.map { it.deviceName })
        m.onLost("AndroKern phone"); assertEquals(listOf("Tablet"), m.devices.map { it.deviceName })
        m.onResolved("AndroKern Tablet", "192.168.1.6", 70000); assertEquals(1, m.devices.size, "a bad port does not replace the good entry")
        m.clear(); assertTrue(m.devices.isEmpty())
    }

    // ---- texts
    @Test fun formatting() {
        assertEquals("999 B", MigrateText.size(999)); assertEquals("2 KB", MigrateText.size(1_500)); assertEquals("1.5 MB", MigrateText.size(1_500_000)); assertEquals("3.20 GB", MigrateText.size(3_200_000_000))
        assertEquals("calculating", MigrateText.eta(-1)); assertEquals("45 s left", MigrateText.eta(45)); assertEquals("2 min left", MigrateText.eta(110)); assertEquals("1 h 1 min left", MigrateText.eta(3660))
        assertEquals("1:48", MigrateText.clock(108)); assertEquals("Brave Ark to OnePlus 13: check that both show maple-river-seven", MigrateText.checkLine("Brave Ark", "OnePlus 13", listOf("maple", "river", "seven")))
        val ui = MigrateUi(done = 50, total = 200, bytesPerSecond = 10); assertEquals(0.25f, ui.fraction); assertEquals(15, ui.etaSeconds); assertNull(MigrateUi().fraction)
    }

    @Test fun everyOutcomeHasAnAppropriateScreen() {
        assertNull(MigrateText.errorFor(Outcome.Done)); assertNull(MigrateText.errorFor(Outcome.Cancelled(false))); assertNotNull(MigrateText.errorFor(Outcome.Cancelled(true)))
        assertEquals(ErrorKind.NewCode, MigrateText.errorFor(Outcome.Rejected(RejectCode.EXPIRED, ""))!!.kind)
        assertEquals(ErrorKind.NewCode, MigrateText.errorFor(Outcome.Rejected(RejectCode.LOCKED, ""))!!.kind)
        assertTrue("2 tries" in MigrateText.errorFor(Outcome.Rejected(RejectCode.WRONG_CODE, "", 2))!!.body)
        assertEquals(ErrorKind.UpdateApp, MigrateText.errorFor(Outcome.Rejected(RejectCode.INCOMPATIBLE, "Update AndroKern on X first"))!!.kind)
        val space = MigrateText.errorFor(Outcome.Refused(RefuseCode.NO_SPACE, 5_000_000_000, 1_000_000_000, ""))!!
        assertEquals(ErrorKind.NoSpace, space.kind); assertTrue("4.00 GB more" in space.body); assertEquals(5_000_000_000, space.needed); assertEquals(1_000_000_000, space.free)
        for (c in FailCode.entries) assertNotNull(MigrateText.errorFor(Outcome.Failed(c, "d")))
        assertEquals(ErrorKind.Network, MigrateText.errorFor(Outcome.Dropped("the other device stopped answering"))!!.kind)
    }

    // ---- QR
    @Test fun theQrCodeDecodesBackToThePairingPayload() {
        val payload = PairingPayload("Brave Ark", "192.168.1.20", 40123, "ab".repeat(32), ByteArray(16) { (it * 7).toByte() })
        val m = QrEncoder.matrix(payload.encode())
        val scale = 6; val quiet = 4; val n = m.size + 2 * quiet
        val px = IntArray(n * scale * n * scale) { -1 }
        for (y in m.indices) for (x in m.indices) if (m[y][x]) for (dy in 0 until scale) for (dx in 0 until scale) px[((y + quiet) * scale + dy) * n * scale + (x + quiet) * scale + dx] = 0xFF000000.toInt()
        val bmp = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(n * scale, n * scale, px)))
        assertEquals(payload, PairingPayload.parse(QRCodeReader().decode(bmp).text))
        assertTrue(!NoScanner.available)
    }

    @Test fun doneScreenTextsAndStamps() {
        assertEquals("5 min 41 s", MigrateText.duration(341)); assertEquals("41 s", MigrateText.duration(41)); assertEquals("1 h 2 min", MigrateText.duration(3750)); assertEquals("", MigrateText.duration(-1))
        assertEquals("4.00 GB in 5 min 41 s \u00b7 checksum verified", MigrateText.doneLine(4_000_000_000, 341))
        assertEquals("1.50 GB \u00b7 checksum verified".replace(" \u00b7", " \u00b7"), MigrateText.doneLine(1_500_000_000, -1))
        assertEquals("41%  38.0 MB/s", MigrateText.speedLine(41, false, 38_000_000)); assertEquals("41%  paused", MigrateText.speedLine(41, true, 38_000_000))
        val start = MigrateUi(step = Step.Confirm)
        val running = MigrateUi(step = Step.Progress).stamped(start, 1_000)
        assertEquals(1_000, running.startedMs)
        val later = running.copy(done = 5, total = 10).stamped(running, 2_000)
        assertEquals(1_000, later.startedMs, "the start is not moved by later events")
        val done = MigrateUi(step = Step.Done).stamped(later, 342_000)
        assertEquals(1_000, done.startedMs); assertEquals(341, done.durationSeconds)
        assertEquals(0, MigrateUi().stamped(done, 9_000).startedMs, "a fresh flow forgets the old transfer")
        assertEquals(50, later.percent)
    }
}
