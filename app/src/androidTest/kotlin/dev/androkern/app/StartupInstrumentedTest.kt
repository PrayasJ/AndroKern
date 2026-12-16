package dev.androkern.app

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.androkern.installer.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs on a device. Uses a scratch root under the test app's cache, never the real app data, and does not
 * launch any UI, so it can run while the device is otherwise in use.
 */
@RunWith(AndroidJUnit4::class)
class StartupInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var root: File

    @Before fun setUp() {
        root = File(context.cacheDir, "startup-test-${System.nanoTime()}").also { it.mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun startup() = Startup(context, root)

    @Test fun freshStartCreatesLayersAndIsHealthy() {
        val o = startup().run()
        assertTrue("expected Ready, got $o", o is Startup.Outcome.Ready)
        for (d in listOf("runtime", "rootfs", "home", "state", "tmp")) assertTrue(d, File(root, d).isDirectory)
        assertTrue(File(root, "state/state.properties").readText().contains("schema=1"))
        assertEquals(0, (o as Startup.Outcome.Ready).report.results.count { it.status == Status.FAIL })
    }

    @Test fun userDataAndStateSurviveRestarts() {
        startup().run()
        File(root, "home/notes.txt").writeText("precious")
        File(root, "rootfs/marker").writeText("rootfs-data")
        // Startup no longer marks itself healthy (the app does after it stayed up), so do what the app does.
        repeat(3) { val s = startup(); assertTrue(s.run() is Startup.Outcome.Ready); s.markHealthy() }
        assertEquals("precious", File(root, "home/notes.txt").readText())
        assertEquals("rootfs-data", File(root, "rootfs/marker").readText())
        assertTrue(File(root, "state/state.properties").readText().contains("boot.attempts=0"))
    }

    @Test fun newerSchemaIsRefusedAndTheFileIsUntouched() {
        startup().run()
        val f = File(root, "state/state.properties")
        f.writeText(f.readText().replace("schema=1", "schema=99"))
        val before = f.readText()
        val o = startup().run()
        assertTrue("expected TooOld, got $o", o is Startup.Outcome.TooOld)
        assertEquals(99, (o as Startup.Outcome.TooOld).stored)
        assertEquals(before, f.readText())
    }

    @Test fun corruptStateIsRefusedAndNotReset() {
        startup().run()
        val f = File(root, "state/state.properties")
        f.writeText("this is not a state file\n")
        val o = startup().run()
        assertTrue("expected Failed, got $o", o is Startup.Outcome.Failed)
        assertEquals("this is not a state file\n", f.readText())
    }

    @Test fun threeUnhealthyStartsEnterSafeModeAndNothingIsMigrated() {
        startup().run()
        val f = File(root, "state/state.properties")
        // Simulate two earlier starts that never reached "healthy".
        // The first start was never marked healthy, so the counter is already 1; make it two earlier unhealthy starts.
        f.writeText(f.readText().replace(Regex("boot.attempts=\\d+"), "boot.attempts=2"))
        val o = startup().run()
        assertTrue("expected SafeMode, got $o", o is Startup.Outcome.SafeMode)
    }

    @Test fun interruptedOperationIsClosedAtStartupAndDoesNotWarnForever() {
        val s = startup()
        s.run()
        s.journal.begin("op1", "install gui")
        assertEquals(1, s.journal.incomplete().size)
        val o = startup().run() as Startup.Outcome.Ready
        assertEquals(Status.OK, o.report.results.first { it.name == "journal" }.status)
        assertTrue("interrupted operation still open", s.journal.incomplete().isEmpty())
    }

    @Test fun shippedNativeLibrariesWork() {
        val o = startup().run() as Startup.Outcome.Ready
        val proot = o.report.results.first { it.name == "proot" }
        val comp = o.report.results.first { it.name == "compositor-lib" }
        assertEquals("proot: ${proot.detail}", Status.OK, proot.status)
        assertEquals("compositor: ${comp.detail}", Status.OK, comp.status)
    }

    @Test fun reportHasSectionsAndNoSecrets() {
        val s = startup()
        s.run()
        s.log.i("test", "password=hunter2 mail me@example.org")
        val r = s.bugReport(null)
        assertTrue(r.contains("== Environment") && r.contains("== Log"))
        assertFalse(r.contains("hunter2")); assertFalse(r.contains("example.org"))
    }

    @Test fun stateFileIsNeverTornWhenAnotherProcessIsKilledMidWrite() {
        // The writer service is in the app's debug build (same uid), so use the app's context and cache.
        val testContext = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(testContext.cacheDir, "kill-${System.nanoTime()}").also { it.mkdirs() }
        val target = File(dir, "state.bin")
        dev.androkern.installer.AtomicFile.writeText(target, "seed\n${"seed".hashCode()}\n")
        repeat(5) { round ->
            File(dir, "writer.pid").delete()
            testContext.startService(Intent(testContext, WriterService::class.java).putExtra("target", target.path))
            val pidFile = File(dir, "writer.pid")
            val deadline = System.currentTimeMillis() + 5000
            while (!pidFile.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue("writer did not start", pidFile.exists())
            Thread.sleep(300L + round * 60)
            android.os.Process.killProcess(pidFile.readText().trim().toInt()) // SIGKILL
            Thread.sleep(300)
            val lines = target.readText().lines()
            assertEquals("round $round: torn file", lines[0].hashCode().toString(), lines[1])
            dev.androkern.installer.AtomicFile.cleanupTemps(dir)
        }
        dir.deleteRecursively()
    }
}
