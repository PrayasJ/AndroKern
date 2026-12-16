package dev.androkern.installer.safety

import dev.androkern.installer.BootGuard
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.tempRoot
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuntimeAndCrashLoopTest {
    private fun layout(f: Fixtures.Fixture = Fixtures.baseInstalled()) = Layout(File(tempRoot(), "data")).also { it.root.mkdirs(); f.populate(it) }
    private fun runtime(l: Layout, v: String, marker: String = v) { l.runtimeDir(v).also { it.mkdirs(); File(it, "VERSION").writeText(marker) } }
    private fun core(l: Layout) = StartupCore(l, StateStore.forApp(l), Journal(l.journalFile),
        extraChecks = { listOf(SafetyChecks.runtimeHealth(l, StateStore(l))) })

    // --- runtime layer: update, atomic switch, rollback ------------------------------------------------------------------

    @Test fun updateSwitchesAtomicallyAndKeepsThePreviousVersionForRollback() {
        val l = layout(); val rt = RuntimeLayers(l, StateStore(l))
        rt.install("1.0") { File(it, "VERSION").writeText("1.0") }; rt.activate("1.0"); rt.confirm()
        rt.install("1.1") { File(it, "VERSION").writeText("1.1") }; rt.activate("1.1")
        assertEquals("1.1", l.currentRuntimeVersion()); assertEquals("1.0", rt.previous); assertEquals("1.1", rt.pending)
        assertTrue(l.runtimeDir("1.0").isDirectory, "the old runtime is still there")
        assertEquals("1.0", rt.rollback()); assertEquals("1.0", l.currentRuntimeVersion())
        assertNull(rt.pending); assertEquals(setOf("1.1"), rt.bad)
        assertFailsWith<IllegalArgumentException> { rt.activate("1.1") }          // a rolled-back version is not offered again
        assertNull(rt.rollback(), "rolling back twice does nothing")
    }

    @Test fun anInstallKilledMidwayLeavesNoVisibleRuntimeAndIsCleanedUp() {
        val l = layout(); val rt = RuntimeLayers(l, StateStore(l)); runtime(l, "1.0"); rt.activate("1.0"); rt.confirm()
        assertFailsWith<IllegalStateException> { rt.install("1.1") { File(it, "partial").writeText("x"); throw IllegalStateException("died") } }
        assertFalse(l.runtimeDir("1.1").exists()); assertEquals(listOf("1.0"), l.installedRuntimes())
        // a REAL death leaves the staging dir behind (no cleanup code ran): startup removes it
        File(l.runtimeRoot, ".staging-1.2").also { it.mkdirs(); File(it, "half").writeText("x") }
        assertEquals(1, rt.cleanupStaging()); assertEquals("1.0", l.currentRuntimeVersion())
    }

    @Test fun deathBetweenRecordingAndSwitchingLeavesTheOldRuntimeActiveAndRollbackSafe() {
        val l = layout(); val st = StateStore(l); val rt = RuntimeLayers(l, st)
        runtime(l, "1.0"); runtime(l, "1.1"); rt.activate("1.0"); rt.confirm()
        // activate() records previous/pending FIRST; simulate dying before the link moved
        st.update { it.with(RuntimeLayers.PREVIOUS, "1.0").with(RuntimeLayers.PENDING, "1.1") }
        assertEquals("1.0", l.currentRuntimeVersion())
        assertEquals("1.0", rt.rollback()); assertEquals("1.0", l.currentRuntimeVersion())
    }

    @Test fun aStaleTempLinkFromAKilledSwitchIsRemovedAndNeverListedAsARuntime() {
        val l = layout(); runtime(l, "1.0"); l.activateRuntime("1.0")
        Files.createSymbolicLink(File(l.runtimeRoot, ".current.tmp-123").toPath(), java.nio.file.Paths.get("1.0"))
        assertEquals(listOf("1.0"), l.installedRuntimes())
        core(l).run()
        assertFalse(File(l.runtimeRoot, ".current.tmp-123").exists()); assertEquals("1.0", l.currentRuntimeVersion())
    }

    @Test fun pruneKeepsCurrentAndPreviousOnlyAndNeverWhilePending() {
        val l = layout(); val rt = RuntimeLayers(l, StateStore(l))
        for (v in listOf("1.0", "1.1", "1.2")) { rt.install(v) { File(it, "VERSION").writeText(v) } }
        rt.activate("1.0"); rt.confirm(); rt.activate("1.1")
        assertTrue(rt.prune().isEmpty(), "pending: keep everything")
        rt.confirm()
        assertEquals(listOf("1.2"), rt.prune()); assertEquals(listOf("1.0", "1.1"), l.installedRuntimes())
    }

    @Test fun aDanglingCurrentLinkIsReportedByTheDoctor() {
        val l = layout(); runtime(l, "1.0"); l.activateRuntime("1.0"); l.runtimeDir("1.0").deleteRecursively()
        val check = SafetyChecks.runtimeHealth(l, StateStore(l)).run()
        assertEquals(dev.androkern.installer.Status.FAIL, check.status)
    }

    // --- crash loop -> safe mode -> rollback -----------------------------------------------------------------------------

    @Test fun threeUnhealthyStartsInARowEnterSafeModeAndSkipMigrations() {
        val l = layout(Fixtures.phase1)
        assertIs<StartupCore.Outcome.Ready>(core(l).run())
        assertIs<StartupCore.Outcome.Ready>(core(l).run())
        val out = assertIs<StartupCore.Outcome.SafeMode>(core(l).run())
        assertEquals(3, out.bootAttempts)
        assertTrue(StateStore(l).load().bool(BootGuard.SAFE))
        // safe mode is sticky until the user leaves it, even across more restarts
        assertIs<StartupCore.Outcome.SafeMode>(core(l).run())
        core(l).leaveSafeMode()
        assertIs<StartupCore.Outcome.Ready>(core(l).run())
    }

    @Test fun aHealthyStartResetsTheCounterSoOccasionalKillsNeverTripSafeMode() {
        val l = layout(Fixtures.phase1)
        repeat(10) { assertIs<StartupCore.Outcome.Ready>(core(l).run()); if (it % 3 != 2) core(l).markHealthy() }
    }

    @Test fun safeModeDoesNotRunMigrationsSoABrokenMigrationCannotKeepTheAppDown() {
        val l = layout(Fixtures.phase1)
        val boom = dev.androkern.installer.Migration(2, "explodes") { _, _ -> throw IllegalStateException("kaboom") }
        fun broken() = StartupCore(l, StateStore.forApp(l, 2), Journal(l.journalFile), dev.androkern.installer.Migrations.all + boom)
        assertIs<StartupCore.Outcome.MigrationFailed>(broken().run())
        assertIs<StartupCore.Outcome.MigrationFailed>(broken().run())
        assertIs<StartupCore.Outcome.SafeMode>(broken().run())     // third start: no migration attempted, recovery UI reachable
        assertEquals(1, StateStore(l).load().schema, "state still at the last good schema")
    }

    @Test fun safeModeRollsBackARuntimeThatWasNeverConfirmedHealthy() {
        val l = layout(); val st = StateStore(l); val rt = RuntimeLayers(l, st)
        rt.install("1.0") { File(it, "VERSION").writeText("1.0") }; rt.activate("1.0")
        core(l).run(); core(l).markHealthy()                           // 1.0 proved itself and is confirmed
        assertNull(rt.pending)
        rt.install("1.1") { File(it, "VERSION").writeText("1.1") }; rt.activate("1.1")   // the update: never gets to be healthy
        assertIs<StartupCore.Outcome.Ready>(core(l).run())
        assertIs<StartupCore.Outcome.Ready>(core(l).run())
        val out = assertIs<StartupCore.Outcome.SafeMode>(core(l).run())
        assertEquals("1.0", out.rolledBackRuntime); assertEquals("1.0", l.currentRuntimeVersion())
        assertEquals(setOf("1.1"), RuntimeLayers(l, st).bad)
        assertEquals("runtime-layer", out.report.results.first { it.name == "runtime-layer" }.name)
        assertEquals(dev.androkern.installer.Status.WARN, out.report.results.first { it.name == "runtime-layer" }.status)
    }

    @Test fun aConfirmedRuntimeIsNeverRolledBackBySafeMode() {
        val l = layout(); val st = StateStore(l); val rt = RuntimeLayers(l, st)
        rt.install("1.0") { File(it, "VERSION").writeText("1.0") }; rt.install("1.1") { File(it, "VERSION").writeText("1.1") }
        rt.activate("1.0"); rt.confirm(); rt.activate("1.1"); rt.confirm()
        repeat(2) { core(l).run() }
        val out = assertIs<StartupCore.Outcome.SafeMode>(core(l).run())
        assertNull(out.rolledBackRuntime); assertEquals("1.1", l.currentRuntimeVersion())
    }

    @Test fun markHealthyConfirmsThePendingRuntime() {
        val l = layout(); val rt = RuntimeLayers(l, StateStore(l))
        rt.install("1.0") { File(it, "VERSION").writeText("1.0") }; rt.activate("1.0")
        core(l).run(); core(l).markHealthy()
        assertNull(RuntimeLayers(l, StateStore(l)).pending)
    }
}
