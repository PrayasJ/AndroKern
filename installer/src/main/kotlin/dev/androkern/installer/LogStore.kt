package dev.androkern.installer

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Local-only log: size-rotated text files in [dir] (`app.log`, `app.log.1`, ...). Nothing here ever leaves the
 * device by itself; the user can export a report ([BugReport]) and decide where it goes. Lines are passed
 * through [Redactor] before they are written, so secrets that slip into a message are not persisted.
 */
class LogStore(
    val dir: File,
    private val maxBytes: Long = 512 * 1024,
    private val keep: Int = 4,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Optional mirror, e.g. android.util.Log in the app. Receives the already redacted message. */
    private val sink: ((level: Char, tag: String, msg: String) -> Unit)? = null,
) {
    private val current get() = File(dir, "app.log")

    private fun fmt() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    @Synchronized
    fun log(level: Char, tag: String, msg: String) {
        val clean = Redactor.redact(msg).replace('\n', ' ')
        sink?.invoke(level, tag, clean)
        try {
            dir.mkdirs()
            if (current.length() > maxBytes) rotate()
            current.appendText("${fmt().format(Date(clock()))} $level $tag $clean\n", Charsets.UTF_8)
        } catch (_: Exception) {
            // Logging must never break the app.
        }
    }

    fun i(tag: String, msg: String) = log('I', tag, msg)
    fun w(tag: String, msg: String) = log('W', tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        log('E', tag, if (t == null) msg else "$msg: ${t.javaClass.simpleName}: ${t.message}")

    private fun rotate() {
        File(dir, "app.log.$keep").delete()
        for (n in keep - 1 downTo 1) File(dir, "app.log.$n").takeIf { it.exists() }?.renameTo(File(dir, "app.log.${n + 1}"))
        current.renameTo(File(dir, "app.log.1"))
    }

    /** The newest [maxChars] characters of log, oldest first, starting at a line boundary. */
    @Synchronized
    fun tail(maxChars: Int = 32 * 1024): String {
        val files = listOf(File(dir, "app.log.1"), current).filter { it.isFile }
        val all = files.joinToString("") { it.readText(Charsets.UTF_8) }
        if (all.length <= maxChars) return all
        val cut = all.substring(all.length - maxChars)
        return cut.substring(cut.indexOf('\n') + 1)
    }

    @Synchronized
    fun clear() {
        dir.listFiles()?.filter { it.name.startsWith("app.log") }?.forEach { it.delete() }
    }
}

/** Masks values of secret-looking keys, URLs (they may carry tokens or names), e-mail addresses and the user name in
 *  home paths. A safety net, not a license to log secrets. */
object Redactor {
    private val secretKv = Regex("""(?i)\b(password|passwd|passphrase|pwd|token|secret|api[_-]?key|authorization)\b(\s*[=:]\s*)(\S+)""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    private val url = Regex("""(?i)\b[a-z][a-z0-9+.-]{1,15}://[^\s"'<>]+""")
    private val homePath = Regex("""/home/[^/\s:"']+""")
    private val sharedPath = Regex("""/storage/emulated/\d+/[^\s"']*""")

    fun redact(text: String): String {
        var t = secretKv.replace(text) { m -> "${m.groupValues[1]}${m.groupValues[2]}<redacted>" }
        t = url.replace(t, "<url>")
        t = homePath.replace(t, "/home/<user>")
        t = sharedPath.replace(t, "/storage/emulated/<n>/<path>")
        return email.replace(t, "<email>")
    }
}
