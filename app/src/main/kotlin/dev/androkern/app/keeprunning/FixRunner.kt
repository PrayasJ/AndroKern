package dev.androkern.app.keeprunning

/** Result of one run of apply, undo or verify. Values are always what was read back, never assumed. */
sealed interface FixOutcome {
    data class Applied(val max: Reading, val monitor: Reading, val snapshot: Snapshot) : FixOutcome
    data class Restored(val max: Reading, val monitor: Reading) : FixOutcome
    /** Verify found the values are no longer at the target (Android reset them, or they were changed). */
    data class NotApplied(val max: Reading, val monitor: Reading) : FixOutcome
    data class Failed(val message: String) : FixOutcome
}

/** The procedures. Only commands that pass [PhantomFix.isAllowed] are ever issued. */
class FixRunner(private val shell: Shell) {
    /** Called with 0 (raise), 1 (monitor), 2 (read back) as each step starts, for the progress screen. */
    var onStep: (Int) -> Unit = {}
    private fun run(argv: List<String>): ShellResult {
        check(PhantomFix.isAllowed(argv)) { "command not on the allow list" }
        return shell.run(argv)
    }

    private fun readMax() = Reading.parse(run(PhantomFix.getMax()))
    private fun readMonitor() = Reading.parse(run(PhantomFix.getMonitor()))
    private fun atTarget(max: Reading, mon: Reading) =
        max == Reading.Set(PhantomFix.MAX_TARGET) && mon == Reading.Set(PhantomFix.MONITOR_TARGET)

    /** [saved] is the snapshot from an earlier apply of ours; it is kept so applying twice never overwrites the real original. */
    fun apply(saved: Snapshot?): FixOutcome = try {
        val m0 = readMax(); val s0 = readMonitor()
        if (m0 == Reading.Unreadable || s0 == Reading.Unreadable) {
            FixOutcome.Failed("Could not read the current values, so nothing was changed.")
        } else {
            val snap = if (atTarget(m0, s0) && saved != null) saved else Snapshot(m0, s0)
            if (atTarget(m0, s0)) FixOutcome.Applied(m0, s0, snap)   // idempotent: nothing to write
            else applyWrites(snap)
        }
    } catch (e: Exception) { FixOutcome.Failed(e.message ?: "Shizuku command failed") }

    private fun applyWrites(snap: Snapshot): FixOutcome {
        onStep(0)
        val a = run(PhantomFix.putMax())
        if (a.exit != 0) return FixOutcome.Failed("The first command failed (${a.output.trim().take(120)}). Nothing was changed.")
        onStep(1)
        val b = run(PhantomFix.putMonitor())
        if (b.exit != 0) {
            val back = rollback(snap)
            return FixOutcome.Failed("The second command failed (${b.output.trim().take(120)}). " + back)
        }
        onStep(2)
        val m = readMax(); val s = readMonitor()
        if (!atTarget(m, s)) {
            val back = rollback(snap)
            return FixOutcome.Failed("Android did not keep the values (read back ${m.encode()} and ${s.encode()}). " + back)
        }
        return FixOutcome.Applied(m, s, snap)
    }

    private fun rollback(snap: Snapshot): String {
        val r = restore(snap)
        return if (r is FixOutcome.Restored) "The earlier values were put back." else "Putting the earlier values back also failed; use Undo or the adb command."
    }

    /** Puts the saved values back. A value that cannot be re-written as-is is deleted, which returns that setting to Android's default. */
    fun restore(snap: Snapshot): FixOutcome = try {
        val a = when (val v = snap.max) {
            is Reading.Set -> if (PhantomFix.validMax(v.value)) PhantomFix.putMax(v.value) else PhantomFix.deleteMax()
            else -> PhantomFix.deleteMax()
        }
        val b = when (val v = snap.monitor) {
            is Reading.Set -> if (v.value == "true" || v.value == "false") PhantomFix.putMonitor(v.value) else PhantomFix.deleteMonitor()
            else -> PhantomFix.deleteMonitor()
        }
        onStep(0); val ra = run(a); onStep(1); val rb = run(b); onStep(2)
        if (ra.exit != 0 || rb.exit != 0) FixOutcome.Failed("Could not put the earlier values back (${(if (ra.exit != 0) ra else rb).output.trim().take(120)}).")
        else FixOutcome.Restored(readMax(), readMonitor())
    } catch (e: Exception) { FixOutcome.Failed(e.message ?: "Shizuku command failed") }

    /** Explicit "check again": reads the two values and reports whether the fix is still in place. */
    fun verify(snap: Snapshot): FixOutcome = try {
        val m = readMax(); val s = readMonitor()
        if (m == Reading.Unreadable || s == Reading.Unreadable) FixOutcome.Failed("Could not read the values.")
        else if (atTarget(m, s)) FixOutcome.Applied(m, s, snap) else FixOutcome.NotApplied(m, s)
    } catch (e: Exception) { FixOutcome.Failed(e.message ?: "Shizuku command failed") }
}
