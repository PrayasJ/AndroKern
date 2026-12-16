package dev.androkern.app.keeprunning

import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's user-service process as the shell user (uid 2000 when Shizuku was started with adb).
 * It refuses everything that is not on [PhantomFix.isAllowed], so even a compromised caller cannot run other commands.
 */
class ShizukuFixService : IShizukuShell.Stub() {
    override fun destroy() { exitProcess(0) }

    override fun exec(argv: Array<String>?): String {
        val cmd = argv?.toList() ?: return ShellResult(-1, "refused").encode()
        if (!PhantomFix.isAllowed(cmd)) return ShellResult(-1, "refused").encode()
        return try {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            p.outputStream.close()
            val out = StringBuilder()
            val t = Thread { p.inputStream.bufferedReader().use { r -> out.append(r.readText().take(4096)) } }.also { it.start() }
            if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return ShellResult(-1, "timed out").encode() }
            t.join(2000)
            ShellResult(p.exitValue(), out.toString()).encode()
        } catch (e: Exception) { ShellResult(-1, e.message ?: "failed").encode() }
    }
}
