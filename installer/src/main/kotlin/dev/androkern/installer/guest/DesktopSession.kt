package dev.androkern.installer.guest

import dev.androkern.installer.Layout
import dev.androkern.installer.exec.Command
import java.io.File

/**
 * The command that runs the desktop session in the guest (`androkern-session`, installed by the gui-xfce add-on).
 *
 * The Wayland socket lives at `/tmp/xdg/wayland-0` inside the guest, which is `rootfs/tmp/xdg/wayland-0` on the host: it is
 * part of the rootfs, so no extra bind is needed and the app's compositor and the guest see the same file. `/dev` is bound
 * whole by [Proot], which already exposes `/dev/kgsl-3d0` to Turnip (spike S1/S2); Android has no `/dev/dri`, so none is bound.
 * The session runs as [user] through `su -l`, which resets the environment, so the script sets its own
 * (XDG_RUNTIME_DIR, WAYLAND_DISPLAY, the GPU variables).
 */
object DesktopSession {
    const val GUEST_RUNTIME_DIR = "/tmp/xdg"
    const val SOCKET_NAME = "wayland-0"
    const val SESSION_SCRIPT = "/opt/androkern/bin/androkern-session"

    /** Where the app's compositor must create its socket (host path). */
    fun socketDir(layout: Layout): File = File(layout.rootfs, GUEST_RUNTIME_DIR.removePrefix("/"))

    fun isInstalled(layout: Layout): Boolean = File(layout.rootfs, SESSION_SCRIPT.removePrefix("/")).isFile

    /** Prepares the socket directory (mode 700, as Wayland requires) and returns it. */
    fun prepareSocketDir(layout: Layout): File = socketDir(layout).also {
        it.mkdirs(); it.setReadable(false, false); it.setWritable(false, false); it.setExecutable(false, false)
        it.setReadable(true, true); it.setWritable(true, true); it.setExecutable(true, true)
    }

    /**
     * [vulkanFix] is an optional extra environment for the session (for example `ANDROKERN_TU_NOUBWC=1`); names must be
     * `ANDROKERN_*` so the app cannot be tricked into passing arbitrary variables.
     */
    fun command(cfg: ProotConfig, user: String, extraEnv: Map<String, String> = emptyMap()): Command {
        require(Accounts.validateUsername(user) == null) { "invalid username" }
        require(extraEnv.keys.all { Regex("^ANDROKERN_[A-Z0-9_]+$").matches(it) }) { "only ANDROKERN_* variables may be passed" }
        require(extraEnv.values.all { Regex("^[A-Za-z0-9_.,:/=-]*$").matches(it) }) { "unsafe environment value" }
        prepareSocketDir(cfg.layout)
        val exports = extraEnv.entries.joinToString("") { "export ${it.key}=${it.value}; " }
        // exec: the shell is replaced by the session script, so signals sent to the process reach it directly.
        return Proot.asUser(cfg, user, "${exports}exec $SESSION_SCRIPT")
    }
}
