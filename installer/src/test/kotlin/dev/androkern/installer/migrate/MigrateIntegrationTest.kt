package dev.androkern.installer.migrate

import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StagedSwap
import dev.androkern.installer.newLayout
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Two in-process devices talking over the in-memory loopback (or real localhost TLS in one test). */
class MigrateIntegrationTest {
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).also { it.isDaemon = true } }
    private val CHUNK = 1024

    private fun info(name: String, schema: Int = 1, arch: String = "arm64-v8a") = DeviceInfo(name, "0.1.0", schema, arch, "13")

    private fun populateSender(l: Layout) {
        val rnd = Random(42)
        File(l.home, "alice/Documents").mkdirs(); File(l.home, "alice/Downloads").mkdirs(); File(l.home, "alice/.ssh").mkdirs(); File(l.home, "alice/.oh-my-zsh").mkdirs()
        File(l.home, "alice/Documents/big.bin").writeBytes(rnd.nextBytes(60_000)); File(l.home, "alice/Documents/small.txt").writeText("hello")
        File(l.home, "alice/Downloads/dl.bin").writeBytes(rnd.nextBytes(20_000)); File(l.home, "alice/.ssh/id").writeText("PRIVATE")
        File(l.home, "alice/.zshrc").writeText("# sender rc"); File(l.home, "alice/.oh-my-zsh/p.zsh").writeText("plugin")
        File(l.home, "alice/run.sh").also { it.writeText("#!/bin/sh"); it.setExecutable(true) }
        Files.createSymbolicLink(File(l.home, "alice/link").toPath(), File("Documents/small.txt").toPath())
        File(l.rootfs, "usr/bin").mkdirs(); File(l.rootfs, "usr/bin/bash").writeBytes(rnd.nextBytes(30_000)); File(l.rootfs, "etc").mkdirs(); File(l.rootfs, "etc/os-release").writeText("debian 13")
        Files.createSymbolicLink(File(l.rootfs, "bin").toPath(), File("usr/bin").toPath())
    }
    private fun populateReceiver(l: Layout) {
        File(l.home, "bob").mkdirs(); File(l.home, "bob/keep.txt").writeText("old home"); File(l.rootfs, "etc").mkdirs(); File(l.rootfs, "etc/os-release").writeText("old rootfs")
    }

    /** Hash of names, kinds, sizes, mtimes and contents of everything under [d]. */
    private fun snapshot(d: File): String {
        val md = Crypto.newSha256()
        d.walkTopDown().sortedBy { it.path }.forEach { f ->
            val p = f.toPath(); md.update(f.relativeTo(d).path.toByteArray()); md.update(f.lastModified().toString().toByteArray())
            if (Files.isSymbolicLink(p)) md.update(Files.readSymbolicLink(p).toString().toByteArray()) else if (f.isFile) md.update(f.readBytes())
        }
        return Crypto.hex(md.digest())
    }

    inner class Rig(val code: String = "123456", val nonce: ByteArray = Crypto.random(16), val clock: () -> Long = System::currentTimeMillis, val sInfo: DeviceInfo = info("Brave Ark"), val rInfo: DeviceInfo = info("OnePlus 13"),
                    val free: () -> Long = { Long.MAX_VALUE / 4 }, val swap: StagedSwap = StagedSwap(), val target: PairTarget = PairTarget.Code(code), fpS: String = "ab".repeat(32), fpR: String = fpS) {
        val sl = newLayout().also { populateSender(it) }
        val rl = newLayout().also { populateReceiver(it) }
        val fps = fpS; val fpr = fpR
        val pairing = PairingSession(code = code, nonce = nonce, clock = clock)
        val sender = SenderSession(sInfo, Sources(sl.home, sl.rootfs, packageList = { "bash\tinstall\n" }), pairing, chunkSize = CHUNK, window = 4, pollMs = 2)
        var receiver = newReceiver(target)
        fun newReceiver(t: PairTarget) = ReceiverSession(rInfo, rl, Journal(File(rl.state, "journal.log")), t, swap = swap, freeSpace = free, pollMs = 2)
        val senderBefore = snapshot(sl.home) + snapshot(sl.rootfs)

        fun connect(): Pair<Loopback, Pair<Future<Outcome>, Future<Outcome>>> {
            val lb = Loopback.pair(fps, fpr)
            return lb to (pool.submit(Callable { sender.run(lb.a) }) to pool.submit(Callable { receiver.run(lb.b) }))
        }
        fun connectWith(lb: Loopback) = pool.submit(Callable { sender.run(lb.a) }) to pool.submit(Callable { receiver.run(lb.b) })
        fun await(cond: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!cond()) { check(System.currentTimeMillis() < end) { "timed out" }; Thread.sleep(2) } }
        /** Drives the user steps: confirm on both, choose, accept. */
        fun drive(sel: Selection, accept: Boolean = true, confirm: Boolean = true) {
            await { sender.words != null && receiver.words != null }
            assertEquals(sender.words, receiver.words, "both screens show the same words")
            if (confirm) { sender.confirmWords(); receiver.confirmWords() } else { sender.denyWords() }
            val err = sender.select(sel); check(err == null) { err!! }
            receiver.acceptPlan(accept)
        }
        fun finish(f: Pair<Future<Outcome>, Future<Outcome>>) = f.first.get(20, TimeUnit.SECONDS) to f.second.get(20, TimeUnit.SECONDS)
        fun untouchedReceiver() {
            assertEquals("old home", File(rl.home, "bob/keep.txt").readText()); assertEquals("old rootfs", File(rl.rootfs, "etc/os-release").readText())
            assertFalse(File(rl.root, "home.before-restore").exists()); assertFalse(File(rl.root, "rootfs.before-restore").exists())
            assertFalse(File(rl.root, "migrate-incoming").exists(), "staging removed"); assertFalse(File(rl.state, "migration-import").exists())
        }
        fun senderReadOnly() = assertEquals(senderBefore, snapshot(sl.home) + snapshot(sl.rootfs), "the sender's data is unchanged")
    }

    private val homeSel = Selection(setOf(Item.HOME, Item.PACKAGE_LIST, Item.APP_SETTINGS), homeExcludes = setOf("alice/Downloads"))

    @Test fun fullMigrationOfHomeSystemAndPackageList() {
        val r = Rig()
        val (_, f) = r.connect()
        r.drive(Selection(setOf(Item.HOME, Item.SYSTEM_FULL, Item.APP_SETTINGS), sensitive = setOf(Sensitive.SSH)))
        val (so, ro) = r.finish(f)
        assertTrue(so is Outcome.Done && ro is Outcome.Done, "$so $ro")
        assertEquals("hello", File(r.rl.home, "alice/Documents/small.txt").readText())
        assertTrue(File(r.rl.home, "alice/Documents/big.bin").readBytes().contentEquals(File(r.sl.home, "alice/Documents/big.bin").readBytes()))
        assertEquals("PRIVATE", File(r.rl.home, "alice/.ssh/id").readText(), "sensitive item only because it was chosen")
        assertTrue(Files.isSymbolicLink(File(r.rl.home, "alice/link").toPath())); assertTrue(File(r.rl.home, "alice/run.sh").canExecute())
        assertEquals("debian 13", File(r.rl.rootfs, "etc/os-release").readText()); assertTrue(Files.isSymbolicLink(File(r.rl.rootfs, "bin").toPath()))
        assertEquals("old home", File(r.rl.root, "home.before-restore/bob/keep.txt").readText())
        assertEquals("old rootfs", File(r.rl.root, "rootfs.before-restore/etc/os-release").readText())
        assertFalse(File(r.rl.root, "migrate-incoming").exists())
        assertTrue(File(r.rl.state, "migration-import").isDirectory)
        r.senderReadOnly()
    }

    @Test fun packageListSelectionAndSensitiveItemsOffByDefault() {
        val r = Rig(); val (_, f) = r.connect()
        r.drive(homeSel)
        val (so, ro) = r.finish(f); assertTrue(so is Outcome.Done && ro is Outcome.Done)
        assertFalse(File(r.rl.home, "alice/.ssh").exists()); assertFalse(File(r.rl.home, "alice/Downloads").exists())
        assertEquals("bash\tinstall\n", File(r.rl.state, "migration-import/meta/packages.list").readText())
        assertEquals("old rootfs", File(r.rl.rootfs, "etc/os-release").readText(), "the system was not selected")
    }

    @Test fun dotfilesOnlyMergesIntoTheExistingHome() {
        val r = Rig(); val (_, f) = r.connect()
        r.drive(Selection(setOf(Item.DOTFILES)))
        val (so, ro) = r.finish(f); assertTrue(so is Outcome.Done && ro is Outcome.Done)
        assertEquals("# sender rc", File(r.rl.home, "alice/.zshrc").readText()); assertEquals("old home", File(r.rl.home, "bob/keep.txt").readText())
        assertFalse(File(r.rl.home, "alice/Documents").exists())
        assertEquals("old home", File(r.rl.root, "home.before-restore/bob/keep.txt").readText())
    }

    @Test fun qrPairingWithPinnedCertificate() {
        val nonce = Crypto.random(16)
        val pairing = PairingSession(code = "111111", nonce = nonce)
        val r = Rig(code = "111111", nonce = nonce, target = PairTarget.Qr(PairingPayload("Brave Ark", "h", 1, "ab".repeat(32), nonce)))
        val (_, f) = r.connect(); r.drive(homeSel)
        val (so, ro) = r.finish(f); assertTrue(so is Outcome.Done && ro is Outcome.Done, "$so $ro")
        assertEquals(3, r.receiver.words!!.size)
        assertEquals(4, Rig().also { it.connect(); it.await { it.receiver.words != null } }.receiver.words!!.size, "typed codes use 4 words")
        assertEquals(64, pairing.secret(AuthMode.QR).size * 4)
    }

    @Test fun qrWithTheWrongCertificateIsRefusedBeforeAnythingIsSent() {
        val nonce = Crypto.random(16)
        val r = Rig(code = "111111", target = PairTarget.Qr(PairingPayload("x", "h", 1, "cd".repeat(32), nonce)))
        val (_, f) = r.connect(); val (_, ro) = r.finish(f)
        assertTrue(ro is Outcome.Failed, "$ro"); r.untouchedReceiver()
    }

    @Test fun aManInTheMiddleWithAnotherCertificateGetsDifferentWordsOrFails() {
        // typed-code path: the receiver sees another certificate than the sender has. The proofs are bound to it, so the pairing fails.
        val r = Rig(fpS = "aa".repeat(32), fpR = "bb".repeat(32)); val (_, f) = r.connect()
        val (so, ro) = r.finish(f)
        assertTrue(so is Outcome.Rejected && ro is Outcome.Rejected, "$so $ro"); r.untouchedReceiver()
    }

    @Test fun wrongCodeIsRejectedAndLocksAfterThreeTries() {
        val r = Rig(code = "123456")
        repeat(3) { i ->
            r.receiver = r.newReceiver(PairTarget.Code("00000$i"))
            val (_, f) = r.connect(); val (so, ro) = r.finish(f)
            assertTrue(so is Outcome.Rejected && ro is Outcome.Rejected, "$so $ro")
            assertEquals(if (i < 2) RejectCode.WRONG_CODE else RejectCode.LOCKED, (ro as Outcome.Rejected).code)
            if (i < 2) assertEquals(2 - i, ro.remaining)
        }
        r.receiver = r.newReceiver(PairTarget.Code("123456"))
        val (_, f) = r.connect(); val (_, ro) = r.finish(f)
        assertEquals(RejectCode.LOCKED, (ro as Outcome.Rejected).code, "the right code no longer works once locked")
        r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun anExpiredCodeIsRejected() {
        var now = 1_000_000L
        val r = Rig(clock = { now }); now += 121_000
        val (_, f) = r.connect(); val (_, ro) = r.finish(f)
        assertEquals(RejectCode.EXPIRED, (ro as Outcome.Rejected).code); r.untouchedReceiver()
    }

    @Test fun aCodeWorksOnlyOnce() {
        val r = Rig(); val (_, f) = r.connect(); r.drive(homeSel); r.finish(f)
        val r2 = r.newReceiver(PairTarget.Code("123456")); r.receiver = r2
        val (_, f2) = r.connect(); assertEquals(RejectCode.USED, (r.finish(f2).second as Outcome.Rejected).code)
    }

    @Test fun versionMismatchOnTheReceiverMeansUpdateFirst() {
        val r = Rig(sInfo = info("old", schema = 3), rInfo = info("new", schema = 2)); val (_, f) = r.connect()
        val (so, ro) = r.finish(f)
        assertTrue(so is Outcome.Rejected && (so as Outcome.Rejected).code == RejectCode.INCOMPATIBLE && "Update" in so.detail, "$so")
        assertTrue(ro is Outcome.Rejected); r.untouchedReceiver()
    }

    @Test fun differentArchitectureOffersNoSystemTransferButPackageListWorks() {
        val r = Rig(rInfo = info("x86 tablet", arch = "x86_64")); val (_, f) = r.connect()
        r.await { r.sender.words != null }
        assertTrue(r.sender.select(Selection(setOf(Item.SYSTEM_FULL)))!!.contains("same processor"))
        r.sender.confirmWords(); r.receiver.confirmWords(); assertEquals(null, r.sender.select(homeSel)); r.receiver.acceptPlan(true)
        val (so, ro) = r.finish(f); assertTrue(so is Outcome.Done && ro is Outcome.Done)
    }

    @Test fun bothSidesMustConfirmBeforeAnythingIsTransferred() {
        val r = Rig(); val (_, f) = r.connect(); r.await { r.sender.words != null && r.receiver.words != null }
        r.sender.confirmWords(); r.sender.select(homeSel); r.receiver.acceptPlan(true)
        Thread.sleep(300)
        assertFalse(f.first.isDone || f.second.isDone, "nothing moves while the receiver has not confirmed")
        assertFalse(File(r.rl.root, "migrate-incoming").exists())
        r.receiver.confirmWords()
        val (so, ro) = r.finish(f); assertTrue(so is Outcome.Done && ro is Outcome.Done)
    }

    @Test fun denyingTheWordsEndsEverythingUntouched() {
        val r = Rig(); val (_, f) = r.connect(); r.await { r.sender.words != null }
        r.receiver.denyWords()
        val (so, ro) = r.finish(f)
        assertTrue(so is Outcome.Cancelled && ro is Outcome.Cancelled, "$so $ro"); r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun receiverOutOfSpaceIsRefusedBeforeAnythingStarts() {
        val r = Rig(free = { 1000 }); val (_, f) = r.connect(); r.drive(homeSel)
        val (so, ro) = r.finish(f)
        assertTrue(so is Outcome.Refused && ro is Outcome.Refused, "$so $ro")
        assertTrue((ro as Outcome.Refused).needed > ro.free && ro.code == RefuseCode.NO_SPACE); r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun aModifiedChunkIsRejectedAndNothingChanges() {
        val r = Rig(); val (lb, f) = r.connect()
        var chunks = 0
        lb.intercept(0) { frame -> if (frame[0].toInt() == 10 && ++chunks == 5) frame.copyOf().also { it[20] = (it[20] + 1).toByte() } else frame }
        r.drive(homeSel); val (so, ro) = r.finish(f)
        assertTrue(ro is Outcome.Failed && (ro as Outcome.Failed).code == FailCode.TAMPERED, "$ro"); assertTrue(so is Outcome.Failed, "$so")
        r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun aWrongOverallChecksumIsRejected() {
        val r = Rig(); val (lb, f) = r.connect()
        // re-tag a changed chunk with a valid-looking frame is impossible without the key; instead corrupt the End's hash
        lb.intercept(0) { frame -> if (frame[0].toInt() == 12) frame.copyOf().also { it[it.size - 40] = (it[it.size - 40] + 1).toByte() } else frame }
        r.drive(homeSel); val (_, ro) = r.finish(f)
        assertTrue(ro is Outcome.Failed && (ro as Outcome.Failed).code == FailCode.CHECKSUM, "$ro"); r.untouchedReceiver()
    }

    @Test fun cancelOnTheSenderLeavesTheReceiverUntouched() {
        val r = Rig(); r.sender.pause(true); val (_, f) = r.connect(); r.drive(homeSel)
        r.await { File(r.rl.root, "migrate-incoming").exists() }
        r.sender.cancel()
        val (so, ro) = r.finish(f)
        assertTrue(so is Outcome.Cancelled && !(so as Outcome.Cancelled).byPeer); assertTrue(ro is Outcome.Cancelled && (ro as Outcome.Cancelled).byPeer)
        r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun cancelOnTheReceiverLeavesItUntouchedAndTheSenderUnchanged() {
        val r = Rig(); r.sender.pause(true); val (_, f) = r.connect(); r.drive(homeSel)
        r.await { File(r.rl.root, "migrate-incoming").exists() }
        r.receiver.cancel()
        val (so, ro) = r.finish(f)
        assertTrue(ro is Outcome.Cancelled && !(ro as Outcome.Cancelled).byPeer, "receiver: $ro"); assertTrue(so is Outcome.Cancelled && (so as Outcome.Cancelled).byPeer, "sender: $so")
        r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun pausePausesAndResumeContinues() {
        val r = Rig(); r.receiver.pause(true); val (_, f) = r.connect(); r.drive(homeSel)
        Thread.sleep(400); assertFalse(f.first.isDone)
        r.receiver.pause(false)
        val (so, ro) = r.finish(f); assertTrue(so is Outcome.Done && ro is Outcome.Done)
    }

    @Test fun swapFailureRollsBackEverything() {
        var n = 0
        val r = Rig(swap = StagedSwap { a, b -> n++; if (n == 4) false else a.renameTo(b) })
        val (_, f) = r.connect(); r.drive(Selection(setOf(Item.HOME, Item.SYSTEM_FULL)))
        val (so, ro) = r.finish(f)
        assertTrue(ro is Outcome.Failed && (ro as Outcome.Failed).code == FailCode.SWAP, "$ro"); assertTrue(so is Outcome.Failed)
        r.untouchedReceiver(); r.senderReadOnly()
    }

    @Test fun resumesAfterADroppedConnectionAtRandomPoints() {
        val rnd = Random(7)
        repeat(6) { round ->
            val r = Rig()
            val (lb, f) = r.connect()
            val side = round % 2
            lb.dropAfter(side, if (side == 0) 5 + rnd.nextInt(60) else 3 + rnd.nextInt(60)) // chunks (sender) or acks (receiver)
            r.drive(homeSel)
            var (so, ro) = r.finish(f)
            assertTrue(so is Outcome.Dropped || so is Outcome.Done, "round $round: $so")
            var tries = 0
            while (!(so is Outcome.Done && ro is Outcome.Done)) {
                assertTrue(so is Outcome.Dropped && ro is Outcome.Dropped, "round $round: $so $ro")
                assertTrue(r.receiver.hasPartial()); assertTrue(++tries < 5)
                val lb2 = Loopback.pair(r.fps, r.fpr); if (rnd.nextBoolean()) lb2.dropAfter(rnd.nextInt(2), 4 + rnd.nextInt(40))
                val f2 = r.connectWith(lb2); val p = r.finish(f2); so = p.first; ro = p.second
            }
            assertEquals("hello", File(r.rl.home, "alice/Documents/small.txt").readText(), "round $round")
            assertTrue(File(r.rl.home, "alice/Documents/big.bin").readBytes().contentEquals(File(r.sl.home, "alice/Documents/big.bin").readBytes()))
            assertEquals("old home", File(r.rl.root, "home.before-restore/bob/keep.txt").readText()); r.senderReadOnly()
        }
    }

    @Test fun resumeAfterTheReceiverAppWasKilledNeedsOnlyANewPairing() {
        val r = Rig(); val (lb, f) = r.connect(); lb.dropAfter(0, 40)
        r.drive(homeSel); val (so, _) = r.finish(f); assertTrue(so is Outcome.Dropped)
        val partial = File(r.rl.root, "migrate-incoming/stream.part").length(); assertTrue(partial > 0)
        // both processes restarted: new sessions, new code, same data
        val r2sender = SenderSession(info("Brave Ark"), Sources(r.sl.home, r.sl.rootfs, packageList = { "bash\tinstall\n" }), PairingSession(code = "999999"), chunkSize = CHUNK, window = 4, pollMs = 2)
        val rec = ReceiverSession(info("OnePlus 13"), r.rl, Journal(File(r.rl.state, "journal.log")), PairTarget.Code("999999"), pollMs = 2)
        assertTrue(rec.hasPartial())
        val lb2 = Loopback.pair("ab".repeat(32))
        val sf = pool.submit(Callable { r2sender.run(lb2.a) }); val rf = pool.submit(Callable { rec.run(lb2.b) })
        r.await { r2sender.words != null && rec.words != null }
        r2sender.confirmWords(); rec.confirmWords(); r2sender.select(homeSel); rec.acceptPlan(true)
        assertTrue(sf.get(20, TimeUnit.SECONDS) is Outcome.Done && rf.get(20, TimeUnit.SECONDS) is Outcome.Done)
        assertEquals("hello", File(r.rl.home, "alice/Documents/small.txt").readText())
    }

    @Test fun theWholeProtocolRunsOverRealTlsOnLocalhost() {
        val cert = SessionCert.generate()
        val l = TlsTransport.listen(cert, bindAddress = java.net.InetAddress.getLoopbackAddress())
        val sl = newLayout().also { populateSender(it) }; val rl = newLayout().also { populateReceiver(it) }
        val nonce = Crypto.random(16)
        val s = SenderSession(info("A"), Sources(sl.home, sl.rootfs), PairingSession(code = "424242", nonce = nonce), chunkSize = 16 * 1024, pollMs = 5)
        val rec = ReceiverSession(info("B"), rl, Journal(File(rl.state, "journal.log")), PairTarget.Qr(PairingPayload("A", "127.0.0.1", l.port, cert.fingerprint, nonce)), pollMs = 5)
        val sf = pool.submit(Callable { s.run(l.accept(10_000)!!) })
        val rf = pool.submit(Callable { rec.run(TlsTransport.connect("127.0.0.1", l.port, cert.fingerprint)) })
        val end = System.currentTimeMillis() + 10_000; while (s.words == null || rec.words == null) { check(System.currentTimeMillis() < end); Thread.sleep(5) }
        assertEquals(s.words, rec.words)
        s.confirmWords(); rec.confirmWords(); s.select(Selection(setOf(Item.HOME))); rec.acceptPlan(true)
        assertTrue(sf.get(30, TimeUnit.SECONDS) is Outcome.Done); assertTrue(rf.get(30, TimeUnit.SECONDS) is Outcome.Done)
        assertEquals("hello", File(rl.home, "alice/Documents/small.txt").readText()); l.close()
    }
}
