package dev.androkern.app.ui

import java.util.concurrent.atomic.AtomicInteger

/** Every place in the app that shows a wait. */
enum class LoaderContext {
    /** Cold start: checking storage, running the doctor, starting Debian (StartingScreen). */
    SessionStart,
    /** The desktop is starting and the compositor has not drawn yet. */
    DesktopStarting,
    /** Installing Debian and its stages (SetupScreen). */
    BaseInstall,
    /** Desktop add-on, apps and GPU installs. */
    AddonInstall,
    /** Look Studio option installs. */
    LookInstall,
    /** Backup, restore and shared-file copies. */
    BackupRestore,
    /** Downloading an update. */
    UpdateDownload,
    /** Checking for an update, verifying a download, any other short busy state. */
    UpdateCheck,
    /** Migrate: looking for the other device. */
    MigrateConnecting,
    /** Migrate: waiting for the other device to start or answer. */
    MigrateWaiting,
    /** Waiting for the network or for the user to resume. */
    NetworkWait,
    /** Anything without a better match. */
    Generic,
}

/** What a context shows: one of the four loops, or one of the four states. */
sealed interface LoaderChoice {
    data class Loop(val variant: HexLoopVariant) : LoaderChoice
    data class State(val state: HexState) : LoaderChoice
}

/** The mapping table from [LoaderContext] to the board's loops and states (docs/DESIGN-GAPS-MOTION.md). */
object LoaderPolicy {
    /** How long the desktop connects (PULSE, calm) before it is treated as a long busy wait (CHASE). */
    const val DESKTOP_PULSE_MS = 8_000L

    private val launches = AtomicInteger(0)

    /** True once per process: the first time the starting screen is shown. */
    fun isFirstLaunchInProcess(): Boolean = launches.getAndIncrement() == 0

    internal fun resetForTest() = launches.set(0)

    fun sessionStart(firstLaunch: Boolean): HexLoopVariant = if (firstLaunch) HexLoopVariant.Draw else HexLoopVariant.Chase

    /** PULSE while connecting, CHASE once it takes longer than [DESKTOP_PULSE_MS]. */
    fun desktopStarting(elapsedMs: Long): HexLoopVariant = if (elapsedMs < DESKTOP_PULSE_MS) HexLoopVariant.Pulse else HexLoopVariant.Chase

    /** The loop for [context]. Contexts whose answer is a state (waiting for the network) fall back to CHASE here; use [choose]. */
    fun variant(context: LoaderContext, firstLaunch: Boolean = false, elapsedMs: Long = 0): HexLoopVariant = when (context) {
        LoaderContext.SessionStart -> sessionStart(firstLaunch)
        LoaderContext.DesktopStarting -> desktopStarting(elapsedMs)
        LoaderContext.BaseInstall, LoaderContext.AddonInstall, LoaderContext.LookInstall, LoaderContext.BackupRestore, LoaderContext.UpdateDownload -> HexLoopVariant.Fill
        LoaderContext.MigrateConnecting, LoaderContext.MigrateWaiting -> HexLoopVariant.Pulse
        LoaderContext.UpdateCheck, LoaderContext.NetworkWait, LoaderContext.Generic -> HexLoopVariant.Chase
    }

    /** Loop or state. Determinate work ([fraction] known) shows PROGRESS; waiting for the network shows PAUSED. */
    fun choose(context: LoaderContext, fraction: Float? = null, firstLaunch: Boolean = false, elapsedMs: Long = 0): LoaderChoice = when {
        context == LoaderContext.NetworkWait -> LoaderChoice.State(HexState.Paused)
        fraction != null && variant(context) == HexLoopVariant.Fill -> LoaderChoice.State(HexState.Progress)
        else -> LoaderChoice.Loop(variant(context, firstLaunch, elapsedMs))
    }

    /** Outcome of a finished task: DONE for success, FAILED for failure. */
    fun outcome(success: Boolean): HexState = if (success) HexState.Done else HexState.Failed
}
