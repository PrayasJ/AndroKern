package dev.androkern.app.keeprunning

/** What Shizuku itself offers right now. */
enum class ShizukuAvail { NotInstalled, Stopped, NeedsPermission, Granted, TooOld }

sealed interface FixState {
    /** Shizuku is not ready to be used; [avail] says why. */
    data class Unavailable(val avail: ShizukuAvail, val denied: Boolean = false) : FixState
    /** Granted; nothing applied by us (or Android reset it, see [wasReset]). */
    data class Ready(val wasReset: Boolean = false) : FixState
    data class Working(val undoing: Boolean) : FixState
    data class Applied(val max: Reading, val monitor: Reading, val snapshot: Snapshot) : FixState
    data class Failed(val message: String) : FixState
}

sealed interface FixEvent {
    data class Availability(val avail: ShizukuAvail, val denied: Boolean = false) : FixEvent
    data object ApplyTapped : FixEvent
    data object UndoTapped : FixEvent
    data object RecheckTapped : FixEvent
    data class Finished(val outcome: FixOutcome) : FixEvent
}

/** The one thing the controller may do as a result of a transition. Only a tap can produce one. */
enum class FixEffect { Apply, Undo, Verify }

data class Step(val state: FixState, val effect: FixEffect? = null)

object FixModel {
    /** The three lines of the "Applying" screen for the running [step] (0 raise, 1 monitor, 2 read back). */
    fun stages(step: Int, undoing: Boolean): List<Pair<String, dev.androkern.app.ui.StageState>> {
        val titles = if (undoing) listOf("Put the process limit back", "Put the process monitor back", "Read the values back")
        else listOf("Raise the process limit", "Stop the process monitor", "Read the values back")
        return titles.mapIndexed { i, t -> t to (if (i < step) dev.androkern.app.ui.StageState.Done else if (i == step) dev.androkern.app.ui.StageState.Active else dev.androkern.app.ui.StageState.Pending) }
    }


    /** [saved] is the persisted snapshot of an earlier apply, or null. */
    fun initial(avail: ShizukuAvail, saved: Snapshot?, denied: Boolean = false): FixState =
        if (avail != ShizukuAvail.Granted) FixState.Unavailable(avail, denied)
        else if (saved != null) FixState.Applied(Reading.Set(PhantomFix.MAX_TARGET), Reading.Set(PhantomFix.MONITOR_TARGET), saved)
        else FixState.Ready()

    fun reduce(s: FixState, e: FixEvent, saved: Snapshot?): Step = when (e) {
        is FixEvent.Availability ->
            if (s is FixState.Working) Step(s)  // never interrupt a running command
            else if (e.avail != ShizukuAvail.Granted) Step(FixState.Unavailable(e.avail, e.denied))
            else if (s is FixState.Unavailable) Step(initial(e.avail, saved))
            else Step(s)
        FixEvent.ApplyTapped ->
            if (s is FixState.Ready || s is FixState.Failed) Step(FixState.Working(false), FixEffect.Apply) else Step(s)
        FixEvent.UndoTapped ->
            if (s is FixState.Applied && s.snapshot.undoable) Step(FixState.Working(true), FixEffect.Undo) else Step(s)
        FixEvent.RecheckTapped ->
            if (s is FixState.Applied) Step(s, FixEffect.Verify) else Step(s)
        is FixEvent.Finished -> Step(when (val o = e.outcome) {
            is FixOutcome.Applied -> FixState.Applied(o.max, o.monitor, o.snapshot)
            is FixOutcome.Restored -> FixState.Ready()
            is FixOutcome.NotApplied -> FixState.Ready(wasReset = true)
            is FixOutcome.Failed -> FixState.Failed(o.message)
        })
    }
}
