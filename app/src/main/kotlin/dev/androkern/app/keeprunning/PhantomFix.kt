package dev.androkern.app.keeprunning

/**
 * The only shell commands the Shizuku path may run, plus read-back parsing. Pure Kotlin so it is host-tested.
 * See docs/PHASE7-SHIZUKU.md for what is verified and what is not.
 */
object PhantomFix {
    const val NAMESPACE = "activity_manager"
    const val MAX_KEY = "max_phantom_processes"
    const val MONITOR_KEY = "settings_enable_monitor_phantom_procs"
    const val MAX_TARGET = "2147483647"
    const val MONITOR_TARGET = "false"

    /** Text shown to the user, identical to the commands that run. */
    const val CMD_MAX = "device_config put activity_manager max_phantom_processes 2147483647"
    const val CMD_MONITOR = "settings put global settings_enable_monitor_phantom_procs false"

    fun getMax() = listOf("device_config", "get", NAMESPACE, MAX_KEY)
    fun getMonitor() = listOf("settings", "get", "global", MONITOR_KEY)
    fun putMax(v: String = MAX_TARGET) = listOf("device_config", "put", NAMESPACE, MAX_KEY, v)
    fun putMonitor(v: String = MONITOR_TARGET) = listOf("settings", "put", "global", MONITOR_KEY, v)
    fun deleteMax() = listOf("device_config", "delete", NAMESPACE, MAX_KEY)
    fun deleteMonitor() = listOf("settings", "delete", "global", MONITOR_KEY)

    private val digits = Regex("[0-9]{1,10}")

    /** Exact-match allow list. Anything else, including extra arguments, shell metacharacters or other keys, is refused. */
    fun isAllowed(argv: List<String>): Boolean = when {
        argv == getMax() || argv == getMonitor() || argv == deleteMax() || argv == deleteMonitor() -> true
        argv.size == 5 && argv.take(4) == listOf("device_config", "put", NAMESPACE, MAX_KEY) -> validMax(argv[4])
        argv.size == 5 && argv.take(4) == listOf("settings", "put", "global", MONITOR_KEY) -> argv[4] == "true" || argv[4] == "false"
        else -> false
    }

    fun validMax(v: String) = digits.matches(v) && v.toLong() <= 2147483647L
}

/** A value as read back from Android. */
sealed interface Reading {
    data object Unset : Reading
    data class Set(val value: String) : Reading
    data object Unreadable : Reading

    companion object {
        /** `device_config get` and `settings get` print "null" for an unset key. Empty output or an error is Unreadable. */
        fun parse(r: ShellResult): Reading {
            if (r.exit != 0) return Unreadable
            val t = r.output.trim()
            return when {
                t.isEmpty() -> Unreadable
                t == "null" -> Unset
                t.lines().size > 1 || t.length > 64 -> Unreadable
                else -> Set(t)
            }
        }
    }

    /** Stable text for saving: "null" for unset. */
    fun encode(): String = when (this) { Unset -> "null"; is Set -> value; Unreadable -> "?" }
}

data class ShellResult(val exit: Int, val output: String) {
    fun encode() = "$exit\n$output"

    companion object {
        fun decode(s: String?): ShellResult {
            if (s == null) return ShellResult(-1, "no answer")
            val i = s.indexOf('\n')
            val code = (if (i < 0) s else s.substring(0, i)).toIntOrNull() ?: return ShellResult(-1, "bad answer")
            return ShellResult(code, if (i < 0) "" else s.substring(i + 1))
        }
    }
}

/** Runs allow-listed commands as the shell user. */
fun interface Shell { fun run(argv: List<String>): ShellResult }

/** The two values as they were before AndroKern changed them. Saved so Undo works after the app restarts. */
data class Snapshot(val max: Reading, val monitor: Reading) {
    /** Nothing to put back when both were already at the target (set by the user earlier, for example with adb). */
    val undoable: Boolean get() = !(max == Reading.Set(PhantomFix.MAX_TARGET) && monitor == Reading.Set(PhantomFix.MONITOR_TARGET))

    fun encode() = "v1;max=${max.encode()};mon=${monitor.encode()}"

    companion object {
        fun decode(s: String?): Snapshot? {
            val p = s?.split(';') ?: return null
            if (p.size != 3 || p[0] != "v1" || !p[1].startsWith("max=") || !p[2].startsWith("mon=")) return null
            fun r(x: String) = when (x) { "null" -> Reading.Unset; "?" -> Reading.Unreadable; else -> Reading.Set(x) }
            return Snapshot(r(p[1].removePrefix("max=")), r(p[2].removePrefix("mon=")))
        }
    }
}
