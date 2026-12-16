package dev.androkern.app.terminal

import android.content.Context
import android.graphics.Typeface
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.exec.Command
import dev.androkern.installer.guest.Proot
import dev.androkern.installer.guest.ProotConfig
import java.io.File

/** What a terminal tab needs to start: the account created at install time and where the rootfs lives. */
data class GuestAccount(val user: String, val shell: String)

object TerminalSessions {
    const val TRANSCRIPT_ROWS = 4000

    /** The account recorded by the installer, or null if the base system is not installed yet. */
    fun account(layout: Layout): GuestAccount? {
        if (!File(layout.rootfs, ".androkern-extracted").exists()) return null
        val s = StateStore(layout).load()
        val user = s.get("account.user") ?: return null
        return GuestAccount(user, s.get("account.shell") ?: "bash")
    }

    /** proot's argv and environment for [user]'s login shell. The native library dir is resolved here, at every launch. */
    fun loginCommand(context: Context, layout: Layout, user: String): Command =
        Proot.loginShell(dev.androkern.app.files.FilesAccess.prootConfig(context, layout, user), user)

    /**
     * Starts a PTY running [cmd]. The emulator itself starts when the view reports its size (TerminalSession.updateSize),
     * so call this and attach the session to a view; or call updateSize yourself (tests do).
     */
    fun start(cmd: Command, client: TerminalSessionClient, cwd: String = "/"): TerminalSession {
        val env = cmd.env.map { "${it.key}=${it.value}" }.toTypedArray()
        // execvp(argv[0], argv): the first element is both the program and argv[0].
        return TerminalSession(cmd.argv.first(), cwd, cmd.argv.toTypedArray(), env, TRANSCRIPT_ROWS, client)
    }

    /** MesloLGS NF (downloaded by the installer for Powerlevel10k) if present, else the system monospace font. */
    fun typeface(layout: Layout): Typeface {
        val f = File(layout.root, "fonts/MesloLGS NF Regular.ttf")
        return if (f.isFile) runCatching { Typeface.createFromFile(f) }.getOrNull() ?: Typeface.MONOSPACE else Typeface.MONOSPACE
    }

    val defaultCursorStyle: Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
}
