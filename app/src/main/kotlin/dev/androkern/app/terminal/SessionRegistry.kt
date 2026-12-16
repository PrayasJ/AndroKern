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

    fun open(context: Context, layout: Layout, account: GuestAccount): Tab {
        val app = context.applicationContext
        val id = nextId++
        lateinit var tab: Tab
        val client = AkSessionClient(app) { remove(tab) }
        val session = TerminalSessions.start(TerminalSessions.loginCommand(app, layout, account.user), client, "/")
        tab = Tab(id, "${account.shell} $id", session, client)
        tabs.add(tab)
        SessionService.start(app)
        dev.androkern.app.audio.AudioBridge.acquire(app, layout, "terminal")
        onChanged?.invoke()
        return tab
    }

    /** The session ended (shell exited or was killed): forget the tab. */
    private fun remove(tab: Tab) {
        tabs.remove(tab)
        if (tabs.isEmpty()) dev.androkern.app.audio.AudioBridge.release("terminal")
        onChanged?.invoke()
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
