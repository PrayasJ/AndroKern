package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LayoutTest {
    @Test fun noRuntimeInitially() {
        val l = newLayout()
        assertNull(l.currentRuntimeVersion())
    }

    @Test fun activateSwitchesAtomicallyAndResolvesAtEveryCall() {
        val l = newLayout()
        l.runtimeDir("1.0").mkdirs(); l.runtimeDir("1.1").mkdirs()
        l.activateRuntime("1.0")
        assertEquals("1.0", l.currentRuntimeVersion())
        l.activateRuntime("1.1")
        assertEquals(l.runtimeDir("1.1"), l.currentRuntimeDir())
        assertTrue(l.runtimeDir("1.0").isDirectory, "previous runtime kept for rollback")
        assertEquals(listOf("1.0", "1.1"), l.installedRuntimes())
    }

    @Test fun cannotActivateAMissingRuntime() {
        assertFailsWith<IllegalArgumentException> { newLayout().activateRuntime("nope") }
    }

    @Test fun danglingLinkIsReportedAsNone() {
        val l = newLayout()
        l.runtimeDir("1.0").mkdirs(); l.activateRuntime("1.0")
        l.runtimeDir("1.0").deleteRecursively()
        assertNull(l.currentRuntimeVersion())
    }

    @Test fun homeIsOutsideTheRootfs() {
        val l = newLayout()
        assertTrue(!l.home.toPath().startsWith(l.rootfs.toPath()))
    }

    @Test fun clearTmpOnlyTouchesTmp() {
        val l = newLayout()
        File(l.tmp, "x").writeText("1"); File(l.home, "keep").writeText("2")
        l.clearTmp()
        assertTrue(!File(l.tmp, "x").exists()); assertTrue(File(l.home, "keep").exists())
    }
}
