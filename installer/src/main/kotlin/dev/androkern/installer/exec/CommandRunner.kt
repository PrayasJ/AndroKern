package dev.androkern.installer.exec

import java.io.File
import java.util.concurrent.TimeUnit

data class Command(val argv: List<String>, val env: Map<String, String> = emptyMap(), val cwd: File? = null)
data class CommandResult(val exitCode: Int, val output: String, val timedOut: Boolean) {
    val ok: Boolean get() = exitCode == 0 && !timedOut
}

/** Runs external commands. A seam so the installer can be tested without proot (tests supply a fake). */
interface CommandRunner {
    /** [stdin] is written then closed; it is how secrets (a password) reach a process without appearing in argv. */
    fun run(cmd: Command, stdin: String? = null, timeoutSec: Long = 600, onLine: (String) -> Unit = {}): CommandResult
}

class ProcessRunner(private val maxOutputChars: Int = 64 * 1024) : CommandRunner {
    override fun run(cmd: Command, stdin: String?, timeoutSec: Long, onLine: (String) -> Unit): CommandResult {
        val pb = ProcessBuilder(cmd.argv).redirectErrorStream(true)
        pb.environment().putAll(cmd.env)
        cmd.cwd?.let { pb.directory(it) }
        val p = pb.start()
        val out = StringBuilder()
        val reader = Thread {
            try {
                p.inputStream.bufferedReader().forEachLine { l ->
                    if (out.length < maxOutputChars) out.append(l).append('\n')
                    onLine(l)
                }
            } catch (_: java.io.IOException) {
            }
        }.also { it.isDaemon = true; it.start() }
        try {
            p.outputStream.use { o -> if (stdin != null) o.write(stdin.toByteArray(Charsets.UTF_8)) }
        } catch (_: java.io.IOException) {
            // the process may exit before reading stdin
        }
        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) p.destroyForcibly().waitFor()
        reader.join(2000)
        return CommandResult(if (finished) p.exitValue() else -1, out.toString(), !finished)
    }
}
