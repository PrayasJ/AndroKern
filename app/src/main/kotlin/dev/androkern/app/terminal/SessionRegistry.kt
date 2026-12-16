package dev.androkern.app.terminal

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.mutableStateListOf
import com.termux.terminal.TerminalSession
import dev.androkern.installer.Layout

/** One terminal tab: a PTY session and the client that bridges it to a view. */
class Tab(val id: Int, val title: String, val session: TerminalSession, val client: AkSessionClient)

/**
 * The sessions of this process. Tabs live here, not in the Activity, so rotating, leaving the app or the Activity being
 * recreated does not touch them; [SessionService] keeps the process alive while any tab is open.
 * Main thread only (TerminalSession posts its callbacks to the thread that created it).
 */
object SessionRegistry {
    /** Observable by Compose. */
    val tabs = mutableStateListOf<Tab>()
    /** Called after the tab list changed (the service refreshes its notification from here). */
    var onChanged: (() -> Unit)? = null
    private var nextId = 1
    private val main = Handler(Looper.getMainLooper())

    /** [startDir]: guest directory to return to (terminal restore); the login shell cds there if it still exists. */
    fun open(context: Context, layout: Layout, account: GuestAccount, startDir: String? = null): Tab {
        val app = context.applicationContext
        val id = nextId++
        lateinit var tab: Tab
        val client = AkSessionClient(app) { remove(tab) }
        snapshotOwner = layout to account.user
        val session = TerminalSessions.start(dev.androkern.installer.guest.Proot.loginShell(
            dev.androkern.app.files.FilesAccess.prootConfig(app, layout, account.user), account.user, startDir), client, "/")
        tab = Tab(id, "${account.shell} $id", session, client)
        tabs.add(tab)
        saveSnapshot()
        SessionService.start(app)
        dev.androkern.app.audio.AudioBridge.acquire(app, layout, "terminal")
        onChanged?.invoke()
        return tab
    }

    /** The session ended (shell exited or was killed): forget the tab. */
    private fun remove(tab: Tab) {
        tabs.remove(tab)
        saveSnapshot()
        if (tabs.isEmpty()) dev.androkern.app.audio.AudioBridge.release("terminal")
        onChanged?.invoke()
    }

    private var snapshotOwner: Pair<Layout, String>? = null

    /**
     * Writes the tab list (title, current directory) so a killed app can bring the tabs back as fresh shells. Best effort and
     * never fatal. The process, scrollback and anything running in a tab cannot be restored (see docs/PHASE7-SAFETY.md).
     */
    private fun saveSnapshot() {
        val (layout, user) = snapshotOwner ?: return
        runCatching {
            val table = dev.androkern.installer.safety.ProcFsTable()
            val snaps = tabs.map { t ->
                val cwd = dev.androkern.installer.safety.SessionSnapshot.shellCwd(layout, user, table, t.session.pid) { pid ->
                    runCatching { java.io.File("/proc/$pid/cwd").canonicalPath }.getOrNull()
                }
                dev.androkern.installer.safety.TabSnapshot(t.title, cwd ?: "")
            }
            dev.androkern.installer.safety.SessionSnapshotStore(layout).save(snaps)
        }
    }

    /** Opens the saved tabs (each back in its directory) when there are any, else one new tab. Returns the tab to show. */
    fun restoreOrOpen(context: Context, layout: Layout, account: GuestAccount): Tab {
        val saved = runCatching { dev.androkern.installer.safety.SessionSnapshotStore(layout).load() }.getOrDefault(emptyList())
        if (saved.isEmpty()) return open(context, layout, account)
        var last: Tab? = null
        for (s in saved) last = open(context, layout, account, dev.androkern.installer.safety.SessionSnapshot.resolveCwd(layout, account.user, s.cwd))
        return last!!
    }

    /**
     * Closes a tab the way a terminal window does: SIGHUP to the session leader (the shell hangs up its jobs), and if it
     * is still running after [graceMs], SIGKILL.
     */
    fun close(tab: Tab, graceMs: Long = 2000) {
        val s = tab.session
        if (!s.isRunning) { remove(tab); return }
        runCatching { Os.kill(s.pid, OsConstants.SIGHUP) }
        main.postDelayed({ if (s.isRunning) s.finishIfRunning() }, graceMs)
    }

    fun closeAll(graceMs: Long = 2000) { tabs.toList().forEach { close(it, graceMs) } }
}
