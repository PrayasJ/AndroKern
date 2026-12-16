package dev.androkern.app.desktop

import android.util.Log
import dev.androkern.installer.Layout
import dev.androkern.installer.safety.OrphanSweeper
import dev.androkern.installer.safety.ProcFsTable
import dev.androkern.installer.safety.ProcessRegistry
import dev.androkern.installer.safety.StaleCleanup

/**
 * Thin Android glue around the pure recovery code in `installer/safety` (all of which is unit tested on the host):
 * what to do around a desktop session start and stop. Runs on the desktop runner's background threads.
 */
object CrashRecovery {
    private const val TAG = "AndroKernRecovery"

    /** Before the compositor creates its socket: stop guest processes that outlived an earlier app process, then remove what they left behind. */
    fun beforeStart(layout: Layout) {
        val registry = ProcessRegistry(layout)
        val killed = OrphanSweeper(registry, ProcFsTable(), android.os.Process.myPid()).sweep()
        val stale = StaleCleanup.run(layout)
        if (killed.isNotEmpty() || stale.removed.isNotEmpty() || stale.skipped.isNotEmpty())
            Log.i(TAG, "orphans stopped=${killed.size} stale removed=${stale.removed.size} skipped=${stale.skipped}")
    }

    /** After a stop or crash: nothing of the session's process tree may stay behind (proot's kill-on-exit is the first line, this is the second). */
    fun afterStop(layout: Layout) {
        OrphanSweeper(ProcessRegistry(layout), ProcFsTable(), android.os.Process.myPid()).killRegistered()
    }
}
