package dev.androkern.installer.guest

import dev.androkern.installer.Layout
import dev.androkern.installer.exec.Command
import java.io.File

/** What the launcher needs. [nativeLibDir] is resolved at EVERY launch (it changes with each app update). */
data class ProotConfig(
    val nativeLibDir: File,
    val layout: Layout,
    val extraBinds: List<Pair<String, String>> = emptyList(),
    val extraEnv: Map<String, String> = emptyMap(),
    val shm: Boolean = true,
)

/**
 * Builds proot command lines (pure functions, unit tested; the device test is the proof they work).
 * Flags are the ones validated in spike S1/S2: `--link2symlink` (hard links), `-0` (fake root), binds for
 * /dev /proc /sys. The user's home lives outside the rootfs and is bound in.
 */
object Proot {
    const val PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    /** Environment for the proot process itself (the loader helpers live next to libproot.so). */
    fun hostEnv(cfg: ProotConfig): Map<String, String> = mapOf(
        "PROOT_LOADER" to File(cfg.nativeLibDir, "libproot-loader.so").path,
        "PROOT_LOADER_32" to File(cfg.nativeLibDir, "libproot-loader32.so").path,
        "PROOT_TMP_DIR" to cfg.layout.tmp.path,
    )

    private fun base(cfg: ProotConfig, user: String?, workDir: String): MutableList<String> {
        val l = cfg.layout
        val a = mutableListOf(
            File(cfg.nativeLibDir, "libproot.so").path, "--link2symlink", "--kill-on-exit", "-0",
            "-r", l.rootfs.path, "-b", "/dev", "-b", "/proc", "-b", "/sys",
        )
        if (cfg.shm) { a += listOf("-b", "${File(l.tmp, "shm").path}:/dev/shm") }
        if (user != null) a += listOf("-b", "${File(l.home, user).path}:/home/$user")
        for ((host, guest) in cfg.extraBinds) a += listOf("-b", "$host:$guest")
        a += listOf("-w", workDir)
        return a
    }

    private fun envArgs(home: String, user: String, shell: String, extra: Map<String, String>): List<String> =
        listOf("/usr/bin/env", "-i", "HOME=$home", "USER=$user", "LOGNAME=$user", "SHELL=$shell", "PATH=$PATH",
            "TERM=xterm-256color", "LANG=C.UTF-8") + extra.map { "${it.key}=${it.value}" }

    /** Runs [argv] in the guest as (fake) root. Used by the installer for apt, useradd and similar. */
    fun asRoot(cfg: ProotConfig, argv: List<String>, workDir: String = "/root"): Command {
        cfg.layout.tmp.resolve("shm").mkdirs()
        return Command(base(cfg, null, workDir) + envArgs("/root", "root", "/bin/bash", cfg.extraEnv) + argv, hostEnv(cfg))
    }

    /** Interactive login shell of [user] (what a terminal session runs): `su -l` starts a clean login environment. */
    fun loginShell(cfg: ProotConfig, user: String, startDir: String? = null): Command {
        cfg.layout.tmp.resolve("shm").mkdirs(); File(cfg.layout.home, user).mkdirs()
        // `su -l` always starts in the home directory (that is what a login does), so a directory to return to (terminal
        // restore) is applied by the shell it starts: cd there if it still exists, then become the login shell again.
        val tail = if (startDir == null) emptyList()
        else listOf("-c", "cd '" + startDir.replace("'", "'\\''") + "' 2>/dev/null; exec \"\$SHELL\" -l")
        return Command(base(cfg, user, "/home/$user") + envArgs("/root", "root", "/bin/bash", cfg.extraEnv) + listOf("/bin/su", "-l", user) + tail, hostEnv(cfg))
    }

    /** Runs a script as [user] via `su -l` (shell setup, p10k, ...). The script is one argv element: no shell re-parsing on our side. */
    fun asUser(cfg: ProotConfig, user: String, script: String): Command {
        cfg.layout.tmp.resolve("shm").mkdirs(); File(cfg.layout.home, user).mkdirs()
        return Command(base(cfg, user, "/home/$user") + envArgs("/root", "root", "/bin/bash", cfg.extraEnv) + listOf("/bin/su", "-l", user, "-c", script), hostEnv(cfg))
    }

    /** Extracts a rootfs tarball into [into] using Android's own tar under proot (the spike S1 method). */
    fun extract(nativeLibDir: File, layout: Layout, tarball: File, into: File): Command = Command(
        listOf(File(nativeLibDir, "libproot.so").path, "--link2symlink", "-0", "/system/bin/tar", "-xzf", tarball.path, "-C", into.path),
        mapOf("PROOT_LOADER" to File(nativeLibDir, "libproot-loader.so").path, "PROOT_LOADER_32" to File(nativeLibDir, "libproot-loader32.so").path, "PROOT_TMP_DIR" to layout.tmp.path),
    )
}
