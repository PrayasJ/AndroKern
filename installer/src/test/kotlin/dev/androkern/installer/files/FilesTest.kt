package dev.androkern.installer.files

import dev.androkern.installer.AtomicFile
import dev.androkern.installer.newLayout
import dev.androkern.installer.tempRoot
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SafePathTest {
    @Test fun sanitizeName() {
        assertEquals("passwd", SafePath.sanitizeName("../../etc/passwd"))
        assertEquals("evil.txt", SafePath.sanitizeName("C:\\x\\evil.txt"))
        assertEquals("a b.txt", SafePath.sanitizeName("  a\u0000 b\u0007.txt "))
        assertNull(SafePath.sanitizeName(".."))
        assertNull(SafePath.sanitizeName("a/.."))
        assertNull(SafePath.sanitizeName("   "))
        assertNull(SafePath.sanitizeName("dir/"))
    }

    @Test fun longNamesKeepExtension() {
        val n = SafePath.sanitizeName("x".repeat(400) + ".jpeg")!!
        assertTrue(n.toByteArray().size <= 255); assertTrue(n.endsWith(".jpeg"))
        val u = SafePath.sanitizeName("é".repeat(300))!!
        assertTrue(u.toByteArray().size <= 255)
    }

    @Test fun segmentsRejectTraversal() {
        assertEquals(listOf("a", "b", "c.txt"), SafePath.segments("a/./b//c.txt"))
        for (bad in listOf("", "/etc/passwd", "a/../b", "..", "a\\b", "a\u0000b", "a/" + "d/".repeat(70) + "f")) assertNull(SafePath.segments(bad), bad)
    }

    @Test fun resolveInsideBlocksEscapeAndSymlinks() {
        val root = tempRoot(); val outside = tempRoot()
        File(root, "d").mkdirs(); File(outside, "secret").writeText("x")
        assertNotNull(SafePath.resolveInside(root, "d/new.txt"))
        assertNull(SafePath.resolveInside(root, "../x"))
        assertNull(SafePath.resolveInside(root, "d/../../x"))
        assertNull(SafePath.resolveInside(root, "/etc"))
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        assertNull(SafePath.resolveInside(root, "link"))
        assertNull(SafePath.resolveInside(root, "link/secret"))
        assertNull(SafePath.resolveInside(root, "link/newfile"))
        Files.createSymbolicLink(File(root, "inner").toPath(), File(root, "d").toPath())
        assertNotNull(SafePath.resolveInside(root, "inner/ok.txt"))
        // sibling with the same prefix is not "inside"
        File(root.parentFile, root.name + "-evil").mkdirs()
        assertFalse(SafePath.isInside(root.canonicalFile, File(root.canonicalPath + "-evil")))
    }

    @Test fun uniqueNames() {
        assertEquals("a.txt", SafePath.uniqueName("a.txt", emptySet()))
        assertEquals("a (1).txt", SafePath.uniqueName("a.txt", setOf("A.TXT")))
        assertEquals("a (2).txt", SafePath.uniqueName("a.txt", setOf("a.txt", "a (1).txt")))
        assertEquals("pack (1).tar.gz", SafePath.uniqueName("pack.tar.gz", setOf("pack.tar.gz")))
        assertEquals(".bashrc (1)", SafePath.uniqueName(".bashrc", setOf(".bashrc")))
    }
}

class TransferPlannerTest {
    private fun d(r: String) = SourceEntry(r, true, 0)
    private fun f(r: String, s: Long = 10) = SourceEntry(r, false, s)

    @Test fun plansTreeUnderUniqueTopName() {
        val p = TransferPlanner.plan(listOf(d("sub"), f("sub/a.txt", 5), f("b.txt", 7)), "Photos", setOf("photos"), 10_000_000_000L)
        assertTrue(p.ok)
        assertEquals("Photos (1)", p.items.first().destRel)
        assertEquals(setOf("Photos (1)", "Photos (1)/sub", "Photos (1)/sub/a.txt", "Photos (1)/b.txt"), p.items.map { it.destRel }.toSet())
        assertEquals(12, p.totalBytes)
        assertEquals(2, p.fileCount)
    }

    @Test fun hostilePathsAndSymlinksAreSkippedAndCounted() {
        val p = TransferPlanner.plan(listOf(f("../evil"), f("/abs"), SourceEntry("l", false, 0, true), f("ok.txt"), f("a/../../x")), "T", emptySet(), null)
        assertEquals(listOf("T", "T/ok.txt"), p.items.map { it.destRel })
        assertEquals(3, p.skipped.first { it.reason == SkipReason.UNSAFE_PATH }.count)
        assertEquals(1, p.skipped.first { it.reason == SkipReason.SYMLINK }.count)
        assertFalse(TransferPlanner.describeSkipped(p.skipped).contains("evil"))
    }

    @Test fun caseOnlyDuplicatesAreRenamedNotOverwritten() {
        val p = TransferPlanner.plan(listOf(f("A.txt"), f("a.TXT"), d("D"), d("d"), f("d/x")), "T", emptySet(), null)
        val dests = p.items.map { it.destRel.lowercase() }
        assertEquals(dests.size, dests.toSet().size)
        assertTrue(p.items.any { it.destRel == "T/a (1).TXT" })
        // a child of the renamed dir follows its renamed parent
        val child = p.items.first { it.srcRel == "d/x" }
        assertTrue(child.destRel.startsWith(p.items.first { it.srcRel == "d" }.destRel + "/"))
    }

    @Test fun orphansWhoseParentWasSkippedAreDropped() {
        val p = TransferPlanner.plan(listOf(SourceEntry("l", true, 0, true), f("l/inside")), "T", emptySet(), null)
        assertEquals(listOf("T"), p.items.map { it.destRel })
    }

    @Test fun spaceCheck() {
        val p = TransferPlanner.plan(listOf(f("big", 500_000_000)), "T", emptySet(), 520_000_000L)
        assertFalse(p.ok); assertTrue(p.error!!.contains("free space"))
        assertTrue(TransferPlanner.plan(listOf(f("big", 500_000_000)), "T", emptySet(), 600_000_000L).ok)
        assertTrue(TransferPlanner.plan(listOf(f("big", 500_000_000)), "T", emptySet(), null).ok)
    }

    @Test fun tooManyEntries() {
        val many = List(TransferPlanner.MAX_ENTRIES + 1) { f("f$it", 0) }
        assertFalse(TransferPlanner.plan(many, "T", emptySet(), null).ok)
    }

    @Test fun singleFile() {
        val p = TransferPlanner.plan(listOf(SourceEntry("", false, 42)), "../notes.txt", setOf("notes.txt"), null, singleFile = true)
        assertEquals(listOf(PlanItem("", "notes (1).txt", false, 42)), p.items)
        assertFalse(TransferPlanner.plan(listOf(SourceEntry("", false, 0, true)), "x", emptySet(), null, singleFile = true).ok)
    }

    @Test fun unknownSizeCountsAsZero() {
        assertEquals(0, TransferPlanner.plan(listOf(f("a", -1)), "T", emptySet(), null).totalBytes)
    }
}

class TransferEngineTest {
    private fun src(map: Map<String, ByteArray>) = object : TransferSource { override fun open(rel: String) = ByteArrayInputStream(map.getValue(rel)) }

    @Test fun importsATreeAtomicallyAndNeverOverwrites() {
        val dest = tempRoot()
        File(dest, "T").mkdirs(); File(dest, "T/keep.txt").writeText("old")
        val entries = listOf(SourceEntry("sub", true, 0), SourceEntry("sub/a.txt", false, 3), SourceEntry("keep.txt", false, 3))
        val plan = TransferPlanner.plan(entries, "T", dest.list()!!.toSet(), null)
        val r = TransferEngine.run(plan, src(mapOf("sub/a.txt" to "abc".toByteArray(), "keep.txt" to "new".toByteArray())), FileSink(dest))
        assertEquals(2, r.copiedFiles); assertEquals(0, r.failedFiles)
        assertEquals("old", File(dest, "T/keep.txt").readText())
        assertEquals("abc", File(dest, "T (1)/sub/a.txt").readText())
        assertEquals("new", File(dest, "T (1)/keep.txt").readText())
        assertTrue(dest.walkTopDown().none { it.name.contains(".tmp-") })
    }

    @Test fun cancelLeavesNoPartialFile() {
        val dest = tempRoot()
        val plan = TransferPlanner.plan(listOf(SourceEntry("big", false, 1_000_000)), "T", emptySet(), null)
        var calls = 0
        val r = TransferEngine.run(plan, src(mapOf("big" to ByteArray(1_000_000))), FileSink(dest), cancelled = { ++calls > 3 })
        assertTrue(r.cancelled)
        assertTrue(dest.walkTopDown().none { it.isFile })
    }

    @Test fun lyingSourceIsStopped() {
        val dest = tempRoot()
        val plan = TransferPlanner.plan(listOf(SourceEntry("f", false, 10)), "T", emptySet(), null)
        val r = TransferEngine.run(plan, src(mapOf("f" to ByteArray(5_000_000))), FileSink(dest))
        assertEquals(1, r.failedFiles)
        assertTrue(dest.walkTopDown().none { it.isFile })
    }

    @Test fun sinkRefusesToEscape() {
        val dest = tempRoot(); val outside = tempRoot()
        Files.createSymbolicLink(File(dest, "T").toPath(), outside.toPath())
        val sink = FileSink(dest)
        assertFailsWith<java.io.IOException> { sink.write("T/x", ByteArrayInputStream(ByteArray(1)), 10) {} }
        assertTrue(outside.list()!!.isEmpty())
    }

    @Test fun exportSkipsSymlinksAndNeverReadsThroughThem() {
        val home = tempRoot(); val secret = tempRoot()
        File(secret, "key").writeText("SECRET")
        File(home, "docs").mkdirs(); File(home, "docs/a.txt").writeText("hello")
        Files.createSymbolicLink(File(home, "docs/out").toPath(), secret.toPath())
        Files.createSymbolicLink(File(home, "docs/key").toPath(), File(secret, "key").toPath())
        val entries = FileScanner.scan(File(home, "docs"))
        assertEquals(2, entries.count { it.isSymlink })
        val plan = TransferPlanner.plan(entries, "docs", emptySet(), null)
        val dest = tempRoot()
        TransferEngine.run(plan, FileSource(File(home, "docs")), FileSink(dest))
        assertEquals("hello", File(dest, "docs/a.txt").readText())
        assertTrue(dest.walkTopDown().none { it.isFile && it.readText() == "SECRET" })
        assertFailsWith<java.io.IOException> { FileSource(File(home, "docs")).open("key") }
    }

    @Test fun atomicCopyFromHelper() {
        val d = tempRoot(); val t = File(d, "x")
        assertEquals(3, AtomicFile.copyFrom(t, ByteArrayInputStream("abc".toByteArray())))
        assertFailsWith<java.io.IOException> { AtomicFile.copyFrom(t, ByteArrayInputStream("zzz".toByteArray())) }
        assertEquals("abc", t.readText())
        AtomicFile.copyFrom(t, ByteArrayInputStream("zzz".toByteArray()), replace = true)
        assertEquals("zzz", t.readText())
    }
}

class DocPathsTest {
    @Test fun parse() {
        assertEquals(DocPaths.Id("home", ""), DocPaths.parse("home:"))
        assertEquals(DocPaths.Id("home", "a/b"), DocPaths.parse("home:a//b/./"))
        assertEquals(DocPaths.Id("shared", "x.txt"), DocPaths.parse("shared:x.txt"))
        for (bad in listOf(null, "", "home", "etc:foo", "home:../x", "home:a/../../x", "home:/abs", "home:a\\b", "home:a\u0000", "rootfs:etc", "home:.ssh", "home:.ssh/id_ed25519", "home:.gnupg/x"))
            assertNull(DocPaths.parse(bad), bad.toString())
        assertNotNull(DocPaths.parse("shared:.ssh")) // only the home hides them
        assertNotNull(DocPaths.parse("home:work/.ssh"))
    }

    @Test fun resolveStaysInsideRoot() {
        val root = tempRoot(); val outside = tempRoot()
        File(root, "d").mkdirs()
        Files.createSymbolicLink(File(root, "esc").toPath(), outside.toPath())
        assertEquals(File(root, "d/f").canonicalFile, DocPaths.resolve(root, DocPaths.parse("home:d/f")!!))
        assertEquals(root.canonicalFile, DocPaths.resolve(root, DocPaths.parse("home:")!!))
        assertNull(DocPaths.resolve(root, DocPaths.parse("home:esc")!!))
        assertNull(DocPaths.resolve(root, DocPaths.parse("home:esc/x")!!))
        assertNull(DocPaths.parse("home:../" + outside.name))
    }

    @Test fun childNamesAndHidden() {
        val home = DocPaths.Id("home", "")
        assertTrue(DocPaths.hidden(home, ".ssh"))
        assertFalse(DocPaths.hidden(DocPaths.Id("home", "w"), ".ssh"))
        assertNull(DocPaths.newChildName("../.ssh", emptySet(), home)) // sanitised to ".ssh", hidden at the home top
        assertNull(DocPaths.newChildName("x/.ssh", emptySet(), home))
        assertEquals("n (1).txt", DocPaths.newChildName("n.txt", setOf("n.txt"), home))
        assertNull(DocPaths.newChildName("..", emptySet(), home))
        assertEquals("a/b", DocPaths.Id("home", "a").child("b").rel)
    }

    @Test fun isChild() {
        val a = DocPaths.Id("home", "a")
        assertTrue(DocPaths.isChild(a, DocPaths.Id("home", "a/b/c")))
        assertTrue(DocPaths.isChild(a, a))
        assertFalse(DocPaths.isChild(a, DocPaths.Id("home", "ab")))
        assertFalse(DocPaths.isChild(a, DocPaths.Id("shared", "a/b")))
        assertTrue(DocPaths.isChild(DocPaths.Id("home", ""), DocPaths.Id("home", "z")))
    }
}

class UrlHandoffTest {
    private fun ok(u: String) = assertTrue(UrlHandoff.validateUrl(u) is UrlHandoff.Validation.Ok, u)
    private fun bad(u: String) = assertTrue(UrlHandoff.validateUrl(u) is UrlHandoff.Validation.Bad, u)

    @Test fun allowsWebUrls() {
        ok("https://example.com"); ok("http://example.com:8080/a?b=c#d"); ok("HTTPS://Example.COM/x"); ok("https://[::1]:3000/"); ok("http://192.168.1.2/")
        ok("https://xn--bcher-kva.example/")
    }

    @Test fun rejectsEverythingElse() {
        for (u in listOf("", "file:///etc/passwd", "javascript:alert(1)", "intent://x#Intent;scheme=http;end", "content://x/y", "mailto:a@b.c", "ftp://x/",
            "data:text/html,hi", "https:example.com", "https:/example.com", "https://", "https:///x", "https://user:pw@example.com/", "https://bank.com@evil.com/",
            "https://exa mple.com", "https://example.com/\nX", "https://example.com/\u0000", "https://bücher.example/", "//example.com", "example.com", "https://" + "a".repeat(3000)))
            bad(u)
    }

    @Test fun parseRequest() {
        assertEquals(UrlHandoff.Parsed.Open("https://a.b/"), UrlHandoff.parseRequest("OPEN https://a.b/"))
        assertTrue(UrlHandoff.parseRequest("open https://a.b/") is UrlHandoff.Parsed.Rejected)
        assertTrue(UrlHandoff.parseRequest("OPENhttps://a.b/") is UrlHandoff.Parsed.Rejected)
        assertTrue(UrlHandoff.parseRequest("OPEN file:///x") is UrlHandoff.Parsed.Rejected)
        assertTrue(UrlHandoff.parseRequest("OPEN https://a.b/ extra") is UrlHandoff.Parsed.Rejected)
        assertTrue(UrlHandoff.parseRequest("OPEN " + "x".repeat(5000)) is UrlHandoff.Parsed.Rejected)
    }

    @Test fun rootfsSymlinkToggle() {
        val rootfs = tempRoot()
        assertFalse(UrlHandoff.isEnabledInRootfs(rootfs))
        UrlHandoff.setEnabledInRootfs(rootfs, true); assertFalse(UrlHandoff.isEnabledInRootfs(rootfs)) // no shim installed: stays off
        File(rootfs, UrlHandoff.SHIM_PATH.removePrefix("/")).apply { parentFile.mkdirs(); writeText("#!/bin/bash") }
        UrlHandoff.setEnabledInRootfs(rootfs, true); assertTrue(UrlHandoff.isEnabledInRootfs(rootfs))
        UrlHandoff.setEnabledInRootfs(rootfs, true); assertTrue(UrlHandoff.isEnabledInRootfs(rootfs))
        UrlHandoff.setEnabledInRootfs(rootfs, false); assertFalse(UrlHandoff.isEnabledInRootfs(rootfs))
        assertFalse(Files.isSymbolicLink(File(rootfs, UrlHandoff.XDG_OPEN_LINK).toPath()))
        // a real file the user put there is never replaced or removed
        val real = File(rootfs, UrlHandoff.XDG_OPEN_LINK); real.parentFile.mkdirs(); real.writeText("mine")
        UrlHandoff.setEnabledInRootfs(rootfs, true); assertEquals("mine", real.readText())
        UrlHandoff.setEnabledInRootfs(rootfs, false); assertEquals("mine", real.readText())
    }
}

class SharedStorageTest {
    @Test fun bindsOnlyWhatExistsAndIsAllowed() {
        val shared = tempRoot(); val all = tempRoot()
        assertEquals(listOf(shared.path to "/home/u/shared"), SharedStorage.binds("u", shared, all, false))
        assertEquals(listOf(shared.path to "/home/u/shared", all.path to "/home/u/Android"), SharedStorage.binds("u", shared, all, true))
        assertEquals(emptyList(), SharedStorage.binds("u", File(shared, "missing"), null, true))
        assertFailsWith<IllegalArgumentException> { SharedStorage.binds("../x", shared, all, true) }
    }

    @Test fun prepareCreatesMountPoints() {
        val l = newLayout(); val ext = tempRoot()
        assertTrue(SharedStorage.prepare(l, "u", SharedStorage.sharedDir(ext)))
        assertTrue(File(l.home, "u/shared").isDirectory && File(l.home, "u/Android").isDirectory && File(ext, "shared").isDirectory)
        assertFalse(SharedStorage.prepare(l, "u", null))
    }

    @Test fun doctorChecks() {
        val shared = tempRoot()
        val r = dev.androkern.installer.Doctor(FilesChecks.checks({ shared }, { false }, { true })).run()
        assertEquals(dev.androkern.installer.Status.OK, r.results[0].status)
        assertEquals(dev.androkern.installer.Status.WARN, r.results[1].status)
        assertEquals(dev.androkern.installer.Status.OK, dev.androkern.installer.Doctor(FilesChecks.checks({ shared }, { true }, { true })).run().results[1].status)
        assertEquals(dev.androkern.installer.Status.OK, dev.androkern.installer.Doctor(FilesChecks.checks({ shared }, { false }, { false })).run().results[1].status)
    }
}
