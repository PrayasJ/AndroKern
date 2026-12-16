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
        assertTrue(catalog.debian.rootfsUrl.startsWith("https://"))
        assertEquals(64, catalog.debian.rootfsSha256.length)
        assertEquals("gui-xfce", catalog.guiXfce.id)
        assertTrue("xwayland" in catalog.guiXfce.packages && "libvulkan1" in catalog.guiXfce.packages)
        assertTrue("firefox-esr" in catalog.guiXfce.packages, "Firefox ESR is the default browser")
        assertTrue(catalog.guiXfce.diskMb >= 800, "the size estimate includes Firefox (about 250 MB)")
        assertTrue(catalog.zsh.components.all { it.commit.length == 40 })
        assertTrue("zsh-autosuggestions" in catalog.zsh.plugins && "fzf" in catalog.zsh.plugins && "z" in catalog.zsh.plugins)
        assertEquals("powerlevel10k/powerlevel10k", catalog.zsh.theme)
        assertEquals(4, catalog.fonts.files.size)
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
