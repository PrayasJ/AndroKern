package dev.androkern.app.keeprunning

import kotlin.test.*

/** Fake device: a key-value store behind device_config/settings, with switches to inject failures. */
private class FakeShell(var max: String? = null, var mon: String? = null) : Shell {
    val log = mutableListOf<List<String>>()
    var failPutMonitor = false
    var ignorePuts = false
    override fun run(argv: List<String>): ShellResult {
        log += argv
        check(PhantomFix.isAllowed(argv))
        val isDc = argv[0] == "device_config"
        return when (argv[1]) {
            "get" -> ShellResult(0, (if (isDc) max else mon) ?: "null").let { it.copy(output = it.output + "\n") }
            "put" -> if (!isDc && failPutMonitor && argv[4] == "false") ShellResult(1, "denied") else {
                if (!ignorePuts) { if (isDc) max = argv[4] else mon = argv[4] }; ShellResult(0, "")
            }
            "delete" -> { if (isDc) max = null else mon = null; ShellResult(0, "") }
            else -> ShellResult(1, "?")
        }
    }
}

class PhantomFixTest {
    @Test fun allowlistAcceptsExactCommands() {
        listOf(PhantomFix.getMax(), PhantomFix.getMonitor(), PhantomFix.putMax(), PhantomFix.putMonitor(), PhantomFix.putMax("32"),
            PhantomFix.putMonitor("true"), PhantomFix.deleteMax(), PhantomFix.deleteMonitor()).forEach { assertTrue(PhantomFix.isAllowed(it), "$it") }
    }

    @Test fun allowlistRefusesEverythingElse() {
        val bad = listOf(
            listOf("sh", "-c", "id"), listOf("device_config", "put", "activity_manager", "max_phantom_processes", "2147483648"),
            listOf("device_config", "put", "activity_manager", "max_phantom_processes", "1; id"),
            listOf("device_config", "put", "activity_manager", "max_phantom_processes", "-1"),
            listOf("device_config", "put", "activity_manager", "max_phantom_processes", ""),
            listOf("device_config", "put", "activity_manager", "other_key", "1"),
            listOf("device_config", "put", "other_ns", "max_phantom_processes", "1"),
            listOf("settings", "put", "global", "settings_enable_monitor_phantom_procs", "1"),
            listOf("settings", "put", "secure", "settings_enable_monitor_phantom_procs", "false"),
            listOf("settings", "put", "global", "adb_enabled", "0"),
            listOf("device_config", "set_sync_disabled_for_tests", "persistent"),
            listOf("device_config", "get", "activity_manager", "max_phantom_processes", "extra"),
            listOf("device_config", "get", "activity_manager"), emptyList(),
            listOf("/system/bin/device_config", "get", "activity_manager", "max_phantom_processes"),
        )
        bad.forEach { assertFalse(PhantomFix.isAllowed(it), "$it") }
    }

    @Test fun readingParse() {
        assertEquals(Reading.Unset, Reading.parse(ShellResult(0, "null\n")))
        assertEquals(Reading.Set("2147483647"), Reading.parse(ShellResult(0, " 2147483647\n")))
        assertEquals(Reading.Set("false"), Reading.parse(ShellResult(0, "false")))
        assertEquals(Reading.Unreadable, Reading.parse(ShellResult(0, "")))
        assertEquals(Reading.Unreadable, Reading.parse(ShellResult(255, "Permission denied")))
        assertEquals(Reading.Unreadable, Reading.parse(ShellResult(0, "a\nb")))
    }

    @Test fun shellResultRoundTrip() {
        assertEquals(ShellResult(0, "x\ny"), ShellResult.decode(ShellResult(0, "x\ny").encode()))
        assertEquals(-1, ShellResult.decode(null).exit)
        assertEquals(-1, ShellResult.decode("junk").exit)
    }

    @Test fun snapshotRoundTrip() {
        val s = Snapshot(Reading.Set("32"), Reading.Unset)
        assertEquals(s, Snapshot.decode(s.encode()))
        assertNull(Snapshot.decode("garbage")); assertNull(Snapshot.decode(null))
        assertTrue(s.undoable)
        assertFalse(Snapshot(Reading.Set("2147483647"), Reading.Set("false")).undoable)
    }

    @Test fun applyWritesAndVerifiesByReadBack() {
        val sh = FakeShell(max = "32", mon = null)
        val out = FixRunner(sh).apply(null) as FixOutcome.Applied
        assertEquals("2147483647", sh.max); assertEquals("false", sh.mon)
        assertEquals(Snapshot(Reading.Set("32"), Reading.Unset), out.snapshot)
        assertEquals(Reading.Set("2147483647"), out.max)
        // reads happen before and after the writes
        val kinds = sh.log.map { it[1] }
        assertEquals(listOf("get", "get", "put", "put", "get", "get"), kinds)
    }

    @Test fun applyTwiceKeepsOriginalSnapshotAndWritesNothing() {
        val sh = FakeShell(max = "32", mon = "true")
        val first = FixRunner(sh).apply(null) as FixOutcome.Applied
        sh.log.clear()
        val second = FixRunner(sh).apply(first.snapshot) as FixOutcome.Applied
        assertEquals(first.snapshot, second.snapshot)
        assertTrue(sh.log.none { it[1] == "put" })
    }

    @Test fun alreadySetByUserIsNotUndoable() {
        val sh = FakeShell(max = "2147483647", mon = "false")
        val out = FixRunner(sh).apply(null) as FixOutcome.Applied
        assertFalse(out.snapshot.undoable)
        assertTrue(sh.log.none { it[1] == "put" })
    }

    @Test fun secondCommandFailureRollsBack() {
        val sh = FakeShell(max = "32", mon = "true").apply { failPutMonitor = true }
        val out = FixRunner(sh).apply(null)
        assertTrue(out is FixOutcome.Failed && "put back" in out.message, "$out")
        assertEquals("32", sh.max); assertEquals("true", sh.mon)
    }

    @Test fun androidIgnoringTheWriteIsReportedAndRolledBack() {
        val sh = FakeShell(max = null, mon = null).apply { ignorePuts = true }
        val out = FixRunner(sh).apply(null)
        assertTrue(out is FixOutcome.Failed && "did not keep" in out.message, "$out")
    }

    @Test fun unreadableValuesChangeNothing() {
        val sh = Shell { ShellResult(1, "nope") }
        val out = FixRunner(sh).apply(null)
        assertTrue(out is FixOutcome.Failed)
    }

    @Test fun undoRestoresPreviousValuesIncludingUnset() {
        val sh = FakeShell(max = "32", mon = null)
        val applied = FixRunner(sh).apply(null) as FixOutcome.Applied
        val r = FixRunner(sh).restore(applied.snapshot) as FixOutcome.Restored
        assertEquals("32", sh.max); assertNull(sh.mon)
        assertEquals(Reading.Unset, r.monitor)
    }

    @Test fun undoWithUnusualPreviousValueFallsBackToDelete() {
        val sh = FakeShell(max = "2147483647", mon = "false")
        FixRunner(sh).restore(Snapshot(Reading.Set("abc; id"), Reading.Set("1")))
        assertNull(sh.max); assertNull(sh.mon)
    }

    @Test fun verifyDetectsReset() {
        val sh = FakeShell(max = "2147483647", mon = "false")
        val snap = Snapshot(Reading.Unset, Reading.Unset)
        assertTrue(FixRunner(sh).verify(snap) is FixOutcome.Applied)
        sh.max = "32"
        assertTrue(FixRunner(sh).verify(snap) is FixOutcome.NotApplied)
    }

    @Test fun runnerRefusesNonAllowListedByConstruction() {
        // a Shell that would run anything still cannot be handed anything off-list by FixRunner
        val seen = mutableListOf<List<String>>()
        FixRunner { seen += it; ShellResult(0, "null") }.apply(null)
        assertTrue(seen.all { PhantomFix.isAllowed(it) })
    }
}

class FixModelTest {
    private val snap = Snapshot(Reading.Set("32"), Reading.Unset)
    private fun step(s: FixState, e: FixEvent, saved: Snapshot? = null) = FixModel.reduce(s, e, saved)

    @Test fun initialStates() {
        assertEquals(FixState.Unavailable(ShizukuAvail.NotInstalled), FixModel.initial(ShizukuAvail.NotInstalled, null))
        assertEquals(FixState.Ready(), FixModel.initial(ShizukuAvail.Granted, null))
        assertTrue(FixModel.initial(ShizukuAvail.Granted, snap) is FixState.Applied)
        assertTrue(FixModel.initial(ShizukuAvail.NeedsPermission, snap) is FixState.Unavailable)
    }

    @Test fun nothingRunsWithoutATap() {
        val states = listOf(FixState.Unavailable(ShizukuAvail.Stopped), FixState.Ready(), FixState.Applied(Reading.Unset, Reading.Unset, snap),
            FixState.Failed("x"), FixState.Working(false))
        val passive = listOf(FixEvent.Availability(ShizukuAvail.Granted), FixEvent.Availability(ShizukuAvail.Stopped),
            FixEvent.Finished(FixOutcome.Failed("x")), FixEvent.Finished(FixOutcome.Restored(Reading.Unset, Reading.Unset)))
        for (s in states) for (e in passive) assertNull(step(s, e).effect, "$s $e")
    }

    @Test fun applyOnlyFromReadyOrFailedWhenGranted() {
        assertEquals(FixEffect.Apply, step(FixState.Ready(), FixEvent.ApplyTapped).effect)
        assertEquals(FixEffect.Apply, step(FixState.Failed("x"), FixEvent.ApplyTapped).effect)
        assertNull(step(FixState.Unavailable(ShizukuAvail.NeedsPermission), FixEvent.ApplyTapped).effect)
        assertNull(step(FixState.Working(false), FixEvent.ApplyTapped).effect)   // no double run
        assertNull(step(FixState.Applied(Reading.Unset, Reading.Unset, snap), FixEvent.ApplyTapped).effect)
    }

    @Test fun undoAndRecheckOnlyWhenApplied() {
        val a = FixState.Applied(Reading.Unset, Reading.Unset, snap)
        assertEquals(FixEffect.Undo, step(a, FixEvent.UndoTapped).effect)
        assertEquals(FixEffect.Verify, step(a, FixEvent.RecheckTapped).effect)
        assertNull(step(FixState.Ready(), FixEvent.UndoTapped).effect)
        val nothing = FixState.Applied(Reading.Unset, Reading.Unset, Snapshot(Reading.Set("2147483647"), Reading.Set("false")))
        assertNull(step(nothing, FixEvent.UndoTapped).effect)
    }

    @Test fun outcomesMapToStates() {
        val applied = FixOutcome.Applied(Reading.Set("2147483647"), Reading.Set("false"), snap)
        assertTrue(step(FixState.Working(false), FixEvent.Finished(applied)).state is FixState.Applied)
        assertEquals(FixState.Ready(), step(FixState.Working(true), FixEvent.Finished(FixOutcome.Restored(Reading.Unset, Reading.Unset))).state)
        assertEquals(FixState.Ready(wasReset = true), step(FixState.Applied(Reading.Unset, Reading.Unset, snap), FixEvent.Finished(FixOutcome.NotApplied(Reading.Unset, Reading.Unset))).state)
        assertEquals(FixState.Failed("boom"), step(FixState.Working(false), FixEvent.Finished(FixOutcome.Failed("boom"))).state)
    }

    @Test fun availabilityTransitions() {
        assertEquals(FixState.Ready(), step(FixState.Unavailable(ShizukuAvail.NeedsPermission), FixEvent.Availability(ShizukuAvail.Granted)).state)
        assertEquals(FixState.Unavailable(ShizukuAvail.Stopped), step(FixState.Ready(), FixEvent.Availability(ShizukuAvail.Stopped)).state)
        assertEquals(FixState.Working(false), step(FixState.Working(false), FixEvent.Availability(ShizukuAvail.Stopped)).state)
        // Shizuku killed mid-run: the Finished(Failed) event reports it, then Apply can be retried
        val f = step(FixState.Working(false), FixEvent.Finished(FixOutcome.Failed("binder died"))).state
        assertEquals(FixEffect.Apply, step(f, FixEvent.ApplyTapped).effect)
    }
}

class FixStagesTest {
    @org.junit.Test fun stagesAdvance() {
                assertEquals(listOf(dev.androkern.app.ui.StageState.Active, dev.androkern.app.ui.StageState.Pending, dev.androkern.app.ui.StageState.Pending), FixModel.stages(0, false).map { it.second })
        assertEquals(listOf(dev.androkern.app.ui.StageState.Done, dev.androkern.app.ui.StageState.Done, dev.androkern.app.ui.StageState.Active), FixModel.stages(2, false).map { it.second })
        assertEquals("Put the process limit back", FixModel.stages(0, true).first().first)
    }
}
