package dev.androkern.installer.guest

import dev.androkern.installer.newLayout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopSessionTest {
    private fun cfg() = ProotConfig(File("/lib"), newLayout())

    @Test fun runsTheSessionScriptAsTheUserThroughSuAndReplacesTheShell() {
        val c = cfg(); val a = DesktopSession.command(c, "alice").argv
        assertEquals(listOf("/bin/su", "-l", "alice", "-c", "exec /opt/androkern/bin/androkern-session"), a.takeLast(5))
        assertTrue(File(c.layout.home, "alice").isDirectory)
    }

    @Test fun keepsTheValidatedProotFlagsAndTheDeviceBind() {
        val a = DesktopSession.command(cfg(), "alice").argv
        for (f in listOf("--link2symlink", "-0", "--kill-on-exit")) assertTrue(f in a, f)
        assertTrue(a.indices.any { a[it] == "-b" && a[it + 1] == "/dev" }, "/dev (kgsl) is bound")
        assertTrue(a.indices.any { a[it] == "-b" && a[it + 1].endsWith(":/dev/shm") }, "shared memory bound")
    }

    @Test fun theSocketDirIsInsideTheRootfsSoTheCompositorAndTheGuestShareIt() {
        val c = cfg(); DesktopSession.command(c, "alice")
        val dir = DesktopSession.socketDir(c.layout)
        assertEquals(File(c.layout.rootfs, "tmp/xdg").path, dir.path)
        assertTrue(dir.isDirectory)
        assertTrue(dir.canRead() && dir.canWrite() && dir.canExecute())
    }

    @Test fun onlyAndroKernVariablesWithSafeValuesCanBePassed() {
        val a = DesktopSession.command(cfg(), "alice", mapOf("ANDROKERN_TU_NOUBWC" to "1")).argv.last()
        assertEquals("export ANDROKERN_TU_NOUBWC=1; exec /opt/androkern/bin/androkern-session", a)
        assertFailsWith<IllegalArgumentException> { DesktopSession.command(cfg(), "alice", mapOf("LD_PRELOAD" to "x")) }
        assertFailsWith<IllegalArgumentException> { DesktopSession.command(cfg(), "alice", mapOf("ANDROKERN_X" to "1; rm -rf /")) }
    }

    @Test fun rejectsABadUsername() {
        assertFailsWith<IllegalArgumentException> { DesktopSession.command(cfg(), "../x") }
    }

    @Test fun installedMeansTheScriptIsInTheRootfs() {
        val c = cfg()
        assertFalse(DesktopSession.isInstalled(c.layout))
        File(c.layout.rootfs, "opt/androkern/bin").mkdirs(); File(c.layout.rootfs, "opt/androkern/bin/androkern-session").writeText("#!")
        assertTrue(DesktopSession.isInstalled(c.layout))
    }
}
