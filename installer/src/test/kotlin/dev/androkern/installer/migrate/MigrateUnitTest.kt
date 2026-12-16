package dev.androkern.installer.migrate

import dev.androkern.installer.StagedSwap
import dev.androkern.installer.SwapException
import dev.androkern.installer.SwapStep
import dev.androkern.installer.newLayout
import dev.androkern.installer.tempRoot
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MigrateUnitTest {
    private fun info(name: String = "A", schema: Int = 1, arch: String = "arm64-v8a", debian: String = "13") = DeviceInfo(name, "0.1.0", schema, arch, debian)

    // ---- crypto, words, wire
    @Test fun wordlistHas256DistinctWordsAndWordsAreDerivedFromTheKey() {
        assertEquals(256, Words.list.size)
        val k1 = Crypto.random(32); val k2 = Crypto.random(32)
        assertEquals(Words.derive(k1, 3), Words.derive(k1, 3))
        assertEquals(3, Words.derive(k1, 3).size)
        assertNotEquals(Words.derive(k1, 4), Words.derive(k2, 4))
    }

    @Test fun wireRoundTripsEveryMessage() {
        val di = info()
        val msgs = listOf(
            Msg.Challenge(1, ByteArray(16) { it.toByte() }), Msg.Auth(1, AuthMode.CODE, ByteArray(16), ByteArray(32), di), Msg.Resume(ByteArray(16), ByteArray(16), ByteArray(32), 5, "d"),
            Msg.AuthOk(ByteArray(32), di, 7), Msg.Reject(RejectCode.WRONG_CODE, "x", 2), Msg.Confirmed, Msg.PlanMsg(PlanSummary(10, 8, 2, "dg", "items=HOME;sens=;ex=", "home"), 4096),
            Msg.Accept(0), Msg.Refuse(RefuseCode.NO_SPACE, 9, 1, "d"), Msg.Chunk(4, byteArrayOf(1, 2, 3), ByteArray(32)), Msg.Ack(9), Msg.End(5, ByteArray(32), ByteArray(32)),
            Msg.Done, Msg.Failed("f"), Msg.Abort("a"), Msg.Pause(true),
        )
        for (m in msgs) { val back = Wire.decode(Wire.encode(m)); assertEquals(m::class, back::class); assertTrue(Wire.encode(back).contentEquals(Wire.encode(m))) }
        assertFailsWith<WireException> { Wire.decode(byteArrayOf(99)) }
        assertFailsWith<WireException> { Wire.decode(byteArrayOf(10, 0, 0)) }
        assertFailsWith<WireException> { Wire.decode(byteArrayOf()) }
    }

    // ---- compatibility
    @Test fun compatibilityDecision() {
        val s = info("old", schema = 2)
        assertTrue(Compat.decide(1, 1, s, info("new", schema = 3)) is Compat.Ok)
        val blocked = Compat.decide(1, 1, s, info("new", schema = 1))
        assertTrue(blocked is Compat.Blocked && blocked.code == Compat.Code.UPDATE_RECEIVER)
        assertTrue((Compat.decide(1, 2, s, info("new", schema = 3)) as Compat.Blocked).code == Compat.Code.PROTOCOL)
        val x86 = Compat.decide(1, 1, s, info("new", schema = 2, arch = "x86_64")) as Compat.Ok
        assertFalse(x86.rootfsAllowed); assertTrue(x86.notes.isNotEmpty())
        val deb = Compat.decide(1, 1, s, info("new", schema = 2, debian = "14")) as Compat.Ok
        assertTrue(deb.rootfsAllowed); assertTrue(deb.notes.any { "package list" in it })
    }

    // ---- pairing
    @Test fun qrPayloadRoundTripsAndRejectsGarbage() {
        val p = PairingPayload("Brave Ark & co", "192.168.1.20", 40123, "ab".repeat(32), ByteArray(16) { it.toByte() })
        assertEquals(p, PairingPayload.parse(p.encode()))
        assertNull(PairingPayload.parse("https://evil/"))
        assertNull(PairingPayload.parse("androkern://pair?v=2&h=x&p=1&f=${"a".repeat(64)}&t=${"0".repeat(32)}"))
        assertNull(PairingPayload.parse(p.encode().replace("p=40123", "p=99999")))
        assertNull(PairingPayload.parse(p.encode().replace("f=", "f=zz")))
    }

    @Test fun pairingSessionExpiresLocksOutAndIsSingleUse() {
        var now = 0L
        val s = PairingSession(code = "123456", clock = { now })
        assertEquals(6, s.code.length)
        assertEquals(PairResult.WRONG, s.attempt { false }); assertEquals(2, s.remainingAttempts)
        assertEquals(PairResult.WRONG, s.attempt { false })
        assertEquals(PairResult.LOCKED, s.attempt { false })
        assertEquals(PairResult.LOCKED, s.attempt { true }, "even the right code is refused once locked")
        val s2 = PairingSession(clock = { now })
        now = 119_000; assertEquals(PairResult.OK, s2.attempt { true }); assertEquals(PairResult.USED, s2.attempt { true })
        val s3 = PairingSession(clock = { now }); now += 120_000; assertEquals(PairResult.EXPIRED, s3.attempt { true }); assertEquals(0, s3.secondsLeft())
        assertTrue(PairingSession().code.all { it.isDigit() })
    }

    @Test fun sessionCertificateIsAValidX509AndTlsPinningWorksOverRealSockets() {
        val cert = SessionCert.generate()
        cert.certificate.verify(cert.certificate.publicKey)
        assertEquals(64, cert.fingerprint.length)
        assertNotEquals(cert.fingerprint, SessionCert.generate().fingerprint)

        val l = TlsTransport.listen(cert, bindAddress = java.net.InetAddress.getLoopbackAddress())
        val srv = Thread { val c = l.accept(10_000)!!; c.send(byteArrayOf(1, 2, 3)); val back = c.receive(5000)!!; c.send(back.reversedArray()); Thread.sleep(300); c.close() }.also { it.start() }
        val client = TlsTransport.connect("127.0.0.1", l.port, cert.fingerprint)
        assertEquals(cert.fingerprint, client.serverFingerprint)
        assertTrue(client.receive(5000)!!.contentEquals(byteArrayOf(1, 2, 3)))
        client.send(byteArrayOf(9, 8)); assertTrue(client.receive(5000)!!.contentEquals(byteArrayOf(8, 9)))
        assertNull(client.receive(50))
        srv.join(); client.close()

        // a different certificate than the one in the QR code is refused at the TLS level
        val l2 = TlsTransport.listen(SessionCert.generate(), bindAddress = java.net.InetAddress.getLoopbackAddress())
        Thread { runCatching { l2.accept(5000) } }.start()
        assertFailsWith<java.io.IOException> { TlsTransport.connect("127.0.0.1", l2.port, cert.fingerprint) }
        l.close(); l2.close()
    }

    // ---- selection and plan
    private fun sampleHome(home: File) {
        File(home, "alice/Documents").mkdirs(); File(home, "alice/Downloads").mkdirs(); File(home, "alice/.ssh").mkdirs(); File(home, "alice/.mozilla/firefox").mkdirs(); File(home, "alice/.oh-my-zsh").mkdirs()
        File(home, "alice/Documents/a.txt").writeText("aaa"); File(home, "alice/Downloads/big.bin").writeBytes(ByteArray(5000))
        File(home, "alice/.ssh/id_ed25519").writeText("SECRET"); File(home, "alice/.mozilla/firefox/logins.json").writeText("{}"); File(home, "alice/.oh-my-zsh/x.zsh").writeText("z")
        File(home, "alice/.zshrc").writeText("# rc"); File(home, "alice/.gitconfig").writeText("[user]")
        File(home, "alice/run.sh").also { it.writeText("#!/bin/sh"); it.setExecutable(true) }
        Files.createSymbolicLink(File(home, "alice/link").toPath(), File("Documents/a.txt").toPath())
        Files.createLink(File(home, "alice/hard.txt").toPath(), File(home, "alice/Documents/a.txt").toPath())
    }
    private fun src(l: dev.androkern.installer.Layout) = Sources(l.home, l.rootfs, packageList = { "bash\tinstall\n" })
    private fun paths(p: Plan) = p.entries.map { it.path }.toSet()

    @Test fun defaultsKeepSensitiveItemsOutAndHonourFolderExcludes() {
        val l = newLayout(); sampleHome(l.home)
        val p = Planner.plan(src(l), Selection(setOf(Item.HOME), homeExcludes = setOf("alice/Downloads")))
        val ps = paths(p)
        assertTrue("home/alice/Documents/a.txt" in ps); assertTrue("home/alice/.zshrc" in ps)
        assertFalse(ps.any { it.startsWith("home/alice/Downloads") }, "excluded folder")
        assertFalse(ps.any { it.contains(".ssh") || it.contains(".mozilla") }, "sensitive items are off by default")
        val withSsh = paths(Planner.plan(src(l), Selection(setOf(Item.HOME), sensitive = setOf(Sensitive.SSH))))
        assertTrue("home/alice/.ssh/id_ed25519" in withSsh); assertFalse(withSsh.any { it.contains(".mozilla") })
        val link = Planner.plan(src(l), Selection(setOf(Item.HOME))).entries.first { it.path == "home/alice/link" }
        assertEquals(Kind.SYMLINK, link.kind); assertEquals("Documents/a.txt", link.link)
        assertEquals(Kind.FILE, Planner.plan(src(l), Selection(setOf(Item.HOME))).entries.first { it.path == "home/alice/hard.txt" }.kind, "hard links become copies")
    }

    @Test fun dotfilesOnlyBringsJustTheShellSetup() {
        val l = newLayout(); sampleHome(l.home)
        val ps = paths(Planner.plan(src(l), Selection(setOf(Item.DOTFILES))))
        assertTrue("home/alice/.zshrc" in ps && "home/alice/.oh-my-zsh/x.zsh" in ps && "home/alice/.gitconfig" in ps)
        assertFalse("home/alice/Documents/a.txt" in ps); assertFalse(ps.any { it.contains(".ssh") })
    }

    @Test fun selectionValidationAndEncoding() {
        val ok = Compat.Ok(true, emptyList()); val noRoot = Compat.Ok(false, emptyList())
        assertNotNull(Selection(emptySet()).validate(ok))
        assertNotNull(Selection(setOf(Item.SYSTEM_FULL, Item.PACKAGE_LIST)).validate(ok))
        assertNotNull(Selection(setOf(Item.SYSTEM_FULL)).validate(noRoot))
        assertNull(Selection(setOf(Item.PACKAGE_LIST)).validate(noRoot))
        assertNotNull(Selection(setOf(Item.HOME), homeExcludes = setOf("../x")).validate(ok))
        val s = Selection(setOf(Item.HOME, Item.PACKAGE_LIST), setOf("alice/Downloads"), setOf(Sensitive.GPG))
        assertEquals(s, Selection.decode(s.encode()))
        assertTrue(Selection.default().sensitive.isEmpty())
    }

    @Test fun inventoryListsFoldersAndSensitiveSeparately() {
        val l = newLayout(); sampleHome(l.home)
        val inv = Inventory.scan(src(l), Compat.Ok(false, emptyList()))
        assertTrue(Item.SYSTEM_FULL !in inv.itemBytes)
        assertEquals(5000L, inv.homeFolders.first { it.first == "alice/Downloads" }.second)
        assertEquals(setOf(Sensitive.SSH, Sensitive.BROWSER), inv.sensitiveBytes.keys)
        assertTrue(Estimate.seconds(100L * 1024 * 1024) == 5L)
        assertFalse(Estimate.check(PlanSummary(100, 100, 1, "", "", ""), 10).ok)
    }

    // ---- archive
    private fun archiveOf(p: Plan) = ArchiveInputStream(p.entries).use { it.readBytes() }

    @Test fun archiveLengthMatchesThePlanAndIsDeterministicAndRoundTrips() {
        val l = newLayout(); sampleHome(l.home)
        val plan = Planner.plan(src(l), Selection(setOf(Item.HOME, Item.PACKAGE_LIST)))
        val a = archiveOf(plan)
        assertEquals(plan.totalBytes, a.size.toLong())
        assertTrue(a.contentEquals(archiveOf(plan)))
        val dest = tempRoot()
        val x = ArchiveExtractor(dest); x.extract(ByteArrayInputStream(a))
        assertEquals("aaa", File(dest, "home/alice/Documents/a.txt").readText())
        assertTrue(Files.isSymbolicLink(File(dest, "home/alice/link").toPath()))
        assertTrue(File(dest, "home/alice/run.sh").canExecute()); assertFalse(File(dest, "home/alice/.zshrc").canExecute())
        assertEquals("bash\tinstall\n", File(dest, "meta/packages.list").readText())
        assertEquals(ByteArray(5000).size, File(dest, "home/alice/Downloads/big.bin").readBytes().size)
    }

    @Test fun aFileThatChangesSizeWhileReadingKeepsTheStreamWellFormed() {
        val l = newLayout(); sampleHome(l.home)
        val plan = Planner.plan(src(l), Selection(setOf(Item.HOME)))
        File(l.home, "alice/Documents/a.txt").writeText("a much longer text than before"); File(l.home, "alice/Downloads/big.bin").writeBytes(ByteArray(10))
        val a = archiveOf(plan); assertEquals(plan.totalBytes, a.size.toLong())
        ArchiveExtractor(tempRoot()).extract(ByteArrayInputStream(a))
    }

    private fun raw(vararg parts: ByteArray) = ArchiveFormat.MAGIC + parts.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(0)
    private fun entry(path: String, kind: Kind, data: ByteArray = ByteArray(0), link: String? = null) =
        ArchiveFormat.header(PlanEntry(path, kind, data.size.toLong(), 0b110_100_100, 0, link)) + data

    @Test fun extractionRejectsUnsafeStreams() {
        fun fails(bytes: ByteArray) = assertFailsWith<ArchiveException> { ArchiveExtractor(tempRoot()).extract(ByteArrayInputStream(bytes)) }
        fails(raw(entry("home", Kind.DIR), entry("home/../evil", Kind.FILE, byteArrayOf(1))))
        fails(raw(entry("/etc/passwd", Kind.FILE, byteArrayOf(1))))
        fails(raw(entry("outside", Kind.DIR)))
        fails(raw(entry("home", Kind.DIR), entry("home/a", Kind.SYMLINK, link = "/etc"), entry("home/a/x", Kind.FILE, byteArrayOf(1))))
        fails(raw(entry("home", Kind.DIR), entry("home/a", Kind.FILE, byteArrayOf(1)), entry("home/a", Kind.FILE, byteArrayOf(2))))
        fails(raw(entry("home", Kind.DIR), entry("home/a/b", Kind.FILE, byteArrayOf(1))))
        fails(("XXXX").toByteArray())
        val good = raw(entry("home", Kind.DIR), entry("home/a", Kind.FILE, ByteArray(100)))
        fails(good.copyOf(good.size - 20)) // truncated
        // a symlink pointing outside is fine as text: it is never followed
        val d = tempRoot(); ArchiveExtractor(d).extract(ByteArrayInputStream(raw(entry("home", Kind.DIR), entry("home/l", Kind.SYMLINK, link = "/etc/passwd"))))
        assertEquals("/etc/passwd", Files.readSymbolicLink(File(d, "home/l").toPath()).toString())
    }

    // ---- staged swap
    @Test fun swapKeepsBeforeRestoreAndRollsBackAllOrNothing() {
        val root = tempRoot()
        fun dir(n: String, content: String) = File(root, n).also { it.mkdirs(); File(it, "f").writeText(content) }
        val a = dir("a", "old-a"); val b = dir("b", "old-b"); val sa = dir("sa", "new-a"); val sb = dir("sb", "new-b")
        StagedSwap().swapAll(listOf(SwapStep(sa, a), SwapStep(sb, b)))
        assertEquals("new-a", File(a, "f").readText()); assertEquals("old-b", File(root, "b.before-restore/f").readText())

        // fail the second target's final rename once: the first one is put back too
        val a2 = dir("a2", "old-a2"); val b2 = dir("b2", "old-b2"); val sa2 = dir("sa2", "new-a2"); val sb2 = dir("sb2", "new-b2")
        var n = 0
        val flaky = StagedSwap { x, y -> n++; if (n == 4) false else x.renameTo(y) } // a2->prev, sa2->a2, b2->prev, sb2->b2 (fails)
        assertFailsWith<SwapException> { flaky.swapAll(listOf(SwapStep(sa2, a2), SwapStep(sb2, b2))) }
        assertEquals("old-a2", File(a2, "f").readText()); assertEquals("old-b2", File(b2, "f").readText())
        assertEquals("new-a2", File(sa2, "f").readText()); assertEquals("new-b2", File(sb2, "f").readText())
        assertFalse(File(root, "a2.before-restore").exists())
    }
}

class PackageListTest {
    @Test fun listsOnlyManuallyInstalledPackages() {
        val status = "Package: bash\nStatus: install ok installed\nVersion: 5\n\nPackage: libc6\nStatus: install ok installed\n\nPackage: gone\nStatus: deinstall ok config-files\n\nPackage: zsh\nStatus: install ok installed\n"
        val ext = "Package: libc6\nAuto-Installed: 1\n\nPackage: bash\nAuto-Installed: 0\n"
        assertEquals("bash\tinstall\nzsh\tinstall\n", PackageList.fromDpkg(status, ext))
    }
}
