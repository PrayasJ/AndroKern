package dev.androkern.app.desktop

import android.content.Context
import dev.androkern.installer.Layout

/** The desktop session inside the guest (`androkern-session` under proot). One instance per start. */
interface GuestDesktop {
    /** Starts the session and returns its process; throws if it cannot be started. */
    fun start(): Process
    /** Ends it: asks nicely first, then makes sure the process is gone. Safe to call twice. */
    fun stop()
}

/** Builds the [GuestDesktop] for [user] (the account recorded at install time). */
typealias GuestDesktopFactory = (context: Context, layout: Layout, user: String) -> GuestDesktop

/**
 * TODO(merge): replace with the adapter over fork F's `DesktopSession` (installer/), which returns the proot Command that
 * runs `androkern-session`. Until then starting the desktop fails with this message instead of crashing.
 */
object NotWiredGuestDesktop {
    val factory: GuestDesktopFactory = { _, _, _ ->
        object : GuestDesktop {
            override fun start(): Process = throw IllegalStateException("The desktop session is not wired up in this build yet.")
            override fun stop() {}
        }
    }
}

/** Generic adapter: runs any [dev.androkern.installer.exec.Command] (argv + env) as the guest session. Use it for the merge. */
class CommandGuestDesktop(
    private val cmd: dev.androkern.installer.exec.Command,
    /** When given, the process writes its pid there before it becomes [cmd], so a later start can find it after an app kill. */
    private val registry: dev.androkern.installer.safety.ProcessRegistry? = null,
) : GuestDesktop {
    @Volatile private var process: Process? = null
    override fun start(): Process {
        val c = registry?.wrap("desktop", cmd) ?: cmd
        val pb = ProcessBuilder(c.argv).redirectErrorStream(true)
        pb.environment().clear(); pb.environment().putAll(c.env)
        return pb.start().also { process = it }
    }
    override fun stop() {
        val p = process ?: return
        p.destroy() // SIGTERM; proot's --kill-on-exit takes the guest tree with it
        if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
    }
}
