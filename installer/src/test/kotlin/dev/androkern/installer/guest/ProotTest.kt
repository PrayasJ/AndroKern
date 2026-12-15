package dev.androkern.installer.guest

import dev.androkern.installer.Layout
import dev.androkern.installer.newLayout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProotTest {
    private fun cfg(layout: Layout = newLayout(), lib: String = "/data/app/~~x/dev.androkern-y/lib/arm64") = ProotConfig(File(lib), layout)

    @Test fun rootCommandHasTheValidatedFlagsAndBinds() {
        val c = cfg(); val cmd = Proot.asRoot(c, listOf("apt-get", "update"))
        val a = cmd.argv
        assertEquals("/data/app/~~x/dev.androkern-y/lib/arm64/libproot.so", a[0])
        for (f in listOf("--link2symlink", "-0", "--kill-on-exit")) assertTrue(f in a, f)
        assertEquals(c.layout.rootfs.path, a[a.indexOf("-r") + 1])
        for (b in listOf("/dev", "/proc", "/sys")) assertTrue(a.indices.any { a[it] == "-b" && a[it + 1] == b }, b)
        assertEquals(listOf("apt-get", "update"), a.takeLast(2))
        assertEquals("root", a.first { it.startsWith("USER=") }.removePrefix("USER="))
    }

    @Test fun environmentIsScrubbedAndLoaderPathsComeFromTheCurrentLibDir() {
        val cmd = Proot.asRoot(cfg(lib = "/new/lib"), listOf("true"))
        val a = cmd.argv
        assertEquals(listOf("/usr/bin/env", "-i"), a.subList(a.indexOf("/usr/bin/env"), a.indexOf("/usr/bin/env") + 2))
        assertEquals("/new/lib/libproot-loader.so", cmd.env["PROOT_LOADER"])
        assertEquals("/new/lib/libproot-loader32.so", cmd.env["PROOT_LOADER_32"])
        assertTrue(cmd.env["PROOT_TMP_DIR"]!!.endsWith("/tmp"))
    }

    @Test fun userSessionsBindTheHomeFromOutsideTheRootfs() {
        val c = cfg(); val cmd = Proot.loginShell(c, "alice")
        val a = cmd.argv
        val i = a.indexOf("${File(c.layout.home, "alice").path}:/home/alice")
        assertTrue(i > 0 && a[i - 1] == "-b", "home bind present")
        assertTrue(File(c.layout.home, "alice").isDirectory)
        assertEquals(listOf("/bin/su", "-l", "alice"), a.takeLast(3))
        assertEquals("/home/alice", a[a.indexOf("-w") + 1])
    }

    @Test fun scriptsAreOneArgumentWithNoShellReparsing() {
        val script = "echo 'a b' ; rm -rf \"\$HOME\""
        val a = Proot.asUser(cfg(), "alice", script).argv
        assertEquals(script, a.last()); assertEquals("-c", a[a.size - 2])
    }

    @Test fun pathsWithSpacesStayOneArgument() {
        val layout = Layout(File(newLayout().root, "dir with space")).also { it.ensure() }
        val a = Proot.asRoot(ProotConfig(File("/lib dir"), layout), listOf("true")).argv
        assertTrue(a.contains(layout.rootfs.path)); assertEquals("/lib dir/libproot.so", a[0])
    }

    @Test fun nothingFromTheHostEnvironmentIsPassedIn() {
        val a = Proot.asRoot(cfg(), listOf("true")).argv
        assertFalse(a.any { it.startsWith("LD_LIBRARY_PATH") || it.startsWith("LD_PRELOAD") })
    }

    @Test fun extractUsesToyboxTarUnderProot() {
        val l = newLayout()
        val cmd = Proot.extract(File("/lib"), l, File("/t/r.tar.gz"), File("/t/out"))
        assertEquals(listOf("/lib/libproot.so", "--link2symlink", "-0", "/system/bin/tar", "-xzf", "/t/r.tar.gz", "-C", "/t/out"), cmd.argv)
    }
}
