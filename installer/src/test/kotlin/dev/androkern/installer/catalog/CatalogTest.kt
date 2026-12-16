package dev.androkern.installer.catalog

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CatalogTest {
    /** The real shipped files, read from the repository: a typo in catalog/ breaks the build. */
    private val catalog = Catalog { File(findCatalogDir(), it).readText() }

    private fun findCatalogDir(): File {
        var d: File? = File("").absoluteFile
        while (d != null) { File(d, "catalog").takeIf { it.isDirectory }?.let { return it }; d = d.parentFile }
        error("catalog/ not found")
    }

    @Test fun shippedCatalogParsesAndIsConsistent() {
        assertEquals("debian", catalog.debian.id)
        assertTrue("sudo" in catalog.debian.packages && "openssh-client" in catalog.debian.packages)
        assertTrue(catalog.debian.rootfsUrl.startsWith("https://"))
        assertEquals(64, catalog.debian.rootfsSha256.length)
        assertEquals("gui-xfce", catalog.guiXfce.id)
        assertTrue("xwayland" in catalog.guiXfce.packages && "libvulkan1" in catalog.guiXfce.packages)
        assertTrue("firefox-esr" !in catalog.guiXfce.packages, "browsers and editors are choices (catalog/apps), not part of the add-on")
        assertTrue(catalog.guiXfce.diskMb in 400..800, "the size estimate is for the desktop alone; apps add their own")
        assertEquals(listOf("firefox", "chrome", "vscode", "zed", "cursor"), catalog.apps.map { it.id })
        assertTrue(catalog.zsh.components.all { it.commit.length == 40 })
        assertTrue("zsh-autosuggestions" in catalog.zsh.plugins && "fzf" in catalog.zsh.plugins && "z" in catalog.zsh.plugins)
        assertEquals("powerlevel10k/powerlevel10k", catalog.zsh.theme)
        assertEquals(4, catalog.fonts.files.size)
    }

    // --- optional apps (catalog/apps) ------------------------------------------------------------------------------------

    @Test fun shippedAppsAreCompleteAndPinned() {
        val apps = catalog.apps.associateBy { it.id }
        assertEquals(setOf(AppGroup.BROWSER), apps.values.filter { it.id in setOf("firefox", "chrome") }.map { it.group }.toSet())
        assertEquals(setOf(AppGroup.EDITOR), apps.values.filter { it.id in setOf("vscode", "zed", "cursor") }.map { it.group }.toSet())
        assertEquals(listOf("firefox-esr"), apps.getValue("firefox").packages)
        assertEquals(null, apps.getValue("firefox").repo, "Firefox comes from the Debian archive")
        for (id in listOf("chrome", "vscode", "cursor")) {
            val r = apps.getValue(id).repo ?: error("$id needs its signed repository")
            assertTrue(r.uri.startsWith("https://") && r.keyPath.endsWith(".asc") && r.keyFingerprint.length == 40, id)
            assertTrue(r.sourcesText.contains("Signed-By: ${r.guestKey}") && r.sourcesText.contains("Architectures: arm64"), id)
        }
        val zed = apps.getValue("zed").tarball ?: error("zed is a tarball")
        assertEquals(64, zed.sha256.length); assertTrue(zed.url.contains(zed.version) && zed.url.endsWith("aarch64.tar.gz"))
        assertEquals("/opt/androkern-apps/zed", zed.extractTo)
        assertTrue(apps.values.all { it.diskMb in 100..1000 })
    }

    @Test fun theCheckedInRepositoryKeysAreTheKeysTheCatalogPins() {
        // Vendor fingerprints verified against the vendors' own pages and the signatures of their Release files (docs/PHASE9-APPS.md).
        assertEquals("BC528686B50D79E339D3721CEB3E94ADBE1229CF", catalog.app("vscode")!!.repo!!.keyFingerprint)
        assertEquals("EB4C1BFD4F042F6DDDCCEC917721F63BD38B4796", catalog.app("chrome")!!.repo!!.keyFingerprint)
        assertEquals("380FF4BCDC34A4BD92A3565342A1772E62E492D6", catalog.app("cursor")!!.repo!!.keyFingerprint)
        for (a in catalog.apps) a.repo?.let { assertEquals(it.keyFingerprint, PgpKey.fingerprint(it.keyContent), a.id) }
    }

    @Test fun aSwappedOrCorruptedKeyIsRejected() {
        val real = File(findCatalogDir(), "apps/vscode.conf").readText()
        val other = File(findCatalogDir(), "apps/keys/anysphere.asc").readText()
        val c = Catalog { p -> when (p) { "apps/index.conf" -> "app=vscode\n"; "apps/vscode.conf" -> real; "apps/keys/microsoft.asc" -> other; else -> error(p) } }
        assertFailsWith<CatalogException> { c.apps }
        val broken = Catalog { p -> when (p) { "apps/index.conf" -> "app=vscode\n"; "apps/vscode.conf" -> real; "apps/keys/microsoft.asc" -> "not a key"; else -> error(p) } }
        assertFailsWith<CatalogException> { broken.apps }
    }

    private val goodZed = File(findCatalogDir(), "apps/zed.conf").readText()
    private fun parseApp(text: String) = App.parse(ConfFile.parse(text)) { File(findCatalogDir(), it).readText() }

    @Test fun appEntriesAreValidated() {
        parseApp(goodZed)
        fun bad(edit: (String) -> String) = assertFailsWith<CatalogException> { parseApp(edit(goodZed)) }
        bad { it.replace("tarball.url=https://", "tarball.url=http://") }
        bad { it.replace(Regex("tarball.sha256=[0-9a-f]+"), "tarball.sha256=abc") }
        bad { it.replace("extract.to=/opt/androkern-apps/zed", "extract.to=/opt/other") }
        bad { it.replace("tarball.check=zed.app/bin/zed", "tarball.check=../x") }
        bad { it.replace("group=editor", "group=game") }
        bad { it + "\npackage=bad name" }
        bad { it + "\npreseed=x y boolean false; rm -rf /" }
        bad { it + "\netc.file=/etc/passwd|x" }
        bad { it + "\nrepo.name=r" } // a repository and a tarball at once
        assertFailsWith<CatalogException> { parseApp("id=x\ngroup=editor\nname=X\nnote=n\ndisk.mb=1\n") } // installs nothing
    }

    @Test fun pgpFingerprintMatchesGpgForAllShippedKeys() {
        // Values printed by `gpg --show-keys --with-fingerprint` on the same files.
        val dir = File(findCatalogDir(), "apps/keys")
        assertEquals("BC528686B50D79E339D3721CEB3E94ADBE1229CF", PgpKey.fingerprint(File(dir, "microsoft.asc").readText()))
        assertEquals("EB4C1BFD4F042F6DDDCCEC917721F63BD38B4796", PgpKey.fingerprint(File(dir, "google-linux.asc").readText()))
        assertEquals("380FF4BCDC34A4BD92A3565342A1772E62E492D6", PgpKey.fingerprint(File(dir, "anysphere.asc").readText()))
    }

    @Test fun repeatedKeysBecomeListsAndCommentsAreIgnored() {
        val c = ConfFile.parse("# c\nid=x\npackage=a\npackage=b\nrootfs.url=https://e/x?a=b\n")
        assertEquals(listOf("a", "b"), c.all("package"))
        assertEquals("https://e/x?a=b", c.one("rootfs.url"))
    }

    private val goodDistro = """
        id=d
        name=D
        version=1
        arch=arm64
        format=tar.gz
        rootfs.url=https://example.org/r.tar.gz
        rootfs.sha256=${"a".repeat(64)}
        rootfs.size=10
        disk.mb=1
    """.trimIndent()

    @Test fun rejectsInsecureUrlBadHashBadArchAndBadPackages() {
        fun bad(edit: (String) -> String) = assertFailsWith<CatalogException> { Distro.parse(ConfFile.parse(edit(goodDistro))) }
        Distro.parse(ConfFile.parse(goodDistro))
        bad { it.replace("https://", "http://") }
        bad { it.replace("a".repeat(64), "A".repeat(64)) }
        bad { it.replace("a".repeat(64), "abc") }
        bad { it.replace("arm64", "x86_64") }
        bad { it.replace("tar.gz", "zip") }
        bad { it + "\npackage=bad name;rm" }
        bad { it.replace("id=d", "id=../etc") }
        bad { it.replace("rootfs.size=10", "rootfs.size=-5") }
        bad { it + "\nrootfs.url=https://other/" } // repeated single-valued key
    }

    @Test fun shellComponentsMustBePinnedAndStayInsideHome() {
        fun parse(comp: String) = ShellProfile.parse(ConfFile.parse("id=z\nname=Z\ncomponent=$comp"))
        val sha = "b".repeat(40)
        parse("a|https://g/a.git|$sha|.a/b")
        assertFailsWith<CatalogException> { parse("a|https://g/a.git|master|.a") }          // branch, not a commit
        assertFailsWith<CatalogException> { parse("a|http://g/a.git|$sha|.a") }              // insecure
        assertFailsWith<CatalogException> { parse("a|https://g/a.git|$sha|/etc") }           // absolute
        assertFailsWith<CatalogException> { parse("a|https://g/a.git|$sha|../../x") }        // escapes
    }

    @Test fun addonMustRequireAKnownDistro() {
        val c = Catalog { path -> when (path) {
            "distros/debian.conf" -> File(findCatalogDir(), path).readText()
            else -> "id=gui\nname=G\nrequires=arch\ndisk.mb=1\nram.mb=1\n"
        } }
        assertFailsWith<CatalogException> { c.guiXfce }
    }
}
