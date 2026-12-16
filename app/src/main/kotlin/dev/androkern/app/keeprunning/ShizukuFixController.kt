package dev.androkern.app.keeprunning

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/**
 * Holds the card's state. Commands run only from [apply], [undo] and [recheck], which the UI calls from button taps;
 * [refresh] only looks at Shizuku's own status and never runs a shell command.
 */
class ShizukuFixController(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("keeprunning", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var removeListener: (() -> Unit)? = null

    /** Which of the three steps (raise the limit, stop the monitor, read back) is running; see [FixModel.stages]. */
    var progressStep by mutableIntStateOf(0)
        private set

    var state: FixState by mutableStateOf(FixModel.initial(ShizukuAvail.NotInstalled, null))
        private set

    private fun saved() = Snapshot.decode(prefs.getString("phantom_snapshot", null))

    fun start() {
        val (a, denied) = ShizukuFixBridge.availability(ctx)
        state = FixModel.initial(a, saved(), denied)
        removeListener = ShizukuFixBridge.listen { main.post { refresh() } }
    }

    fun stop() { removeListener?.invoke(); removeListener = null }

    fun refresh() {
        val (a, denied) = ShizukuFixBridge.availability(ctx)
        dispatch(FixEvent.Availability(a, denied))
    }

    fun requestPermission() { if (!ShizukuFixBridge.requestPermission()) refresh() }
    fun apply() = dispatch(FixEvent.ApplyTapped)
    fun undo() = dispatch(FixEvent.UndoTapped)
    fun recheck() = dispatch(FixEvent.RecheckTapped)

    private fun dispatch(e: FixEvent) {
        val step = FixModel.reduce(state, e, saved())
        state = step.state
        val effect = step.effect ?: return
        val snap = saved()
        progressStep = 0
        io.execute {
            val outcome = try {
                ShizukuFixBridge.withShell(ctx) { sh ->
                    val r = FixRunner(sh).also { it.onStep = { i -> main.post { progressStep = i } } }
                    when (effect) {
                        FixEffect.Apply -> r.apply(snap)
                        FixEffect.Undo -> r.restore(snap ?: Snapshot(Reading.Unset, Reading.Unset))
                        FixEffect.Verify -> r.verify(snap ?: Snapshot(Reading.Unset, Reading.Unset))
                    }
                }
            } catch (t: Throwable) { FixOutcome.Failed("Shizuku: ${t.message ?: t.javaClass.simpleName}") }
            main.post {
                when (outcome) {
                    is FixOutcome.Applied -> prefs.edit().putString("phantom_snapshot", outcome.snapshot.encode()).apply()
                    is FixOutcome.Restored, is FixOutcome.NotApplied -> prefs.edit().remove("phantom_snapshot").apply()
                    is FixOutcome.Failed -> {}
                }
                state = FixModel.reduce(state, FixEvent.Finished(outcome), saved()).state
            }
        }
    }
}
