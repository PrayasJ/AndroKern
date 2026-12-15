package dev.androkern.installer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BootGuardAndDoctorTest {
    @Test fun repeatedUnhealthyStartsEnableSafeMode() {
        val l = newLayout(); val s = StateStore(l)
        s.save(AppState(1))
        val g = BootGuard(s, threshold = 3)
        assertFalse(g.begin().safeMode); assertFalse(g.begin().safeMode)
        assertTrue(g.begin().safeMode)
        assertTrue(g.isSafeMode())
        g.leaveSafeMode()
        assertFalse(g.isSafeMode())
        assertEquals(0, s.load().int(BootGuard.ATTEMPTS))
    }

    @Test fun healthyStartResetsTheCounter() {
        val l = newLayout(); val s = StateStore(l)
        s.save(AppState(1))
        val g = BootGuard(s, threshold = 3)
        g.begin(); g.begin(); g.markHealthy()
        assertFalse(g.begin().safeMode); assertFalse(g.begin().safeMode)
    }

    @Test fun doctorOnAFreshHealthyInstall() {
        val l = newLayout(); val s = StateStore(l); val j = Journal(l.journalFile)
        val runner = MigrationRunner(l, s, j)
        runner.run()
        val r = Doctor(CoreChecks.all(l, s, j, runner.supportedSchema, minFreeBytes = 1)).run()
        assertTrue(r.healthy, r.toText())
        assertEquals(Status.WARN, r.results.first { it.name == "runtime" }.status)
    }

    @Test fun doctorReportsInterruptedOperationsMissingLayersAndNewerState() {
        val l = newLayout(); val s = StateStore(l); val j = Journal(l.journalFile)
        j.begin("x", "install gui")
        s.save(AppState(99))
        l.rootfs.deleteRecursively()
        val r = Doctor(CoreChecks.all(l, s, j, supportedSchema = 1, minFreeBytes = 1)).run()
        assertEquals(Status.FAIL, r.worst)
        assertEquals(Status.FAIL, r.results.first { it.name == "layout" }.status)
        assertEquals(Status.FAIL, r.results.first { it.name == "state" }.status)
        assertEquals(Status.WARN, r.results.first { it.name == "journal" }.status)
    }

    @Test fun aCrashingCheckBecomesAFailureNotACrash() {
        val r = Doctor(listOf(Check { error("boom") })).run()
        assertEquals(Status.FAIL, r.worst)
    }
}
