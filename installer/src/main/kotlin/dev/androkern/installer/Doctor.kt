package dev.androkern.installer

import java.io.File

enum class Status { OK, WARN, FAIL }

data class CheckResult(val name: String, val status: Status, val detail: String)

fun interface Check {
    fun run(): CheckResult
}

data class Report(val results: List<CheckResult>) {
    val worst: Status get() = results.maxOfOrNull { it.status } ?: Status.OK
    val healthy: Boolean get() = worst != Status.FAIL
    fun toText(): String = results.joinToString("\n") { "[${it.status}] ${it.name}: ${it.detail}" }
}

/** Runs checks; a check that throws is reported as FAIL, it never takes the doctor down. Android-specific checks (proot, Vulkan, compositor) are added by the app. */
class Doctor(private val checks: List<Check>) {
    fun run(): Report = Report(checks.map { c ->
        try { c.run() } catch (t: Throwable) { CheckResult("check", Status.FAIL, "check crashed: ${t.javaClass.simpleName}: ${t.message}") }
    })
}

object CoreChecks {
    fun all(
        layout: Layout,
        store: StateStore,
        journal: Journal,
        supportedSchema: Int,
        minFreeBytes: Long = 512L * 1024 * 1024,
    ): List<Check> = listOf(
        Check {
            val missing = listOf(layout.runtimeRoot, layout.rootfs, layout.home, layout.state, layout.tmp).filter { !it.isDirectory }
            if (missing.isEmpty()) CheckResult("layout", Status.OK, "all layers present")
            else CheckResult("layout", Status.FAIL, "missing: ${missing.joinToString { it.name }}")
        },
        Check {
            val probe = File(layout.tmp, ".doctor-probe")
            try {
                AtomicFile.writeText(probe, "ok")
                probe.delete()
                CheckResult("writable", Status.OK, "storage is writable")
            } catch (e: Exception) {
                CheckResult("writable", Status.FAIL, "cannot write: ${e.message}")
            }
        },
        Check {
            val free = layout.root.usableSpace
            val mb = free / (1024 * 1024)
            if (free >= minFreeBytes) CheckResult("free-space", Status.OK, "$mb MB free")
            else CheckResult("free-space", Status.WARN, "only $mb MB free (want at least ${minFreeBytes / (1024 * 1024)} MB)")
        },
        Check {
            try {
                val s = store.load()
                when {
                    s.schema > supportedSchema -> CheckResult("state", Status.FAIL, "schema ${s.schema} is newer than supported $supportedSchema (downgrade refused)")
                    s.schema < supportedSchema -> CheckResult("state", Status.WARN, "schema ${s.schema} needs migration to $supportedSchema")
                    else -> CheckResult("state", Status.OK, "schema ${s.schema}")
                }
            } catch (e: CorruptStateException) {
                CheckResult("state", Status.FAIL, "corrupt: ${e.message}")
            }
        },
        Check {
            val v = layout.currentRuntimeVersion()
            if (v != null) CheckResult("runtime", Status.OK, "current runtime $v")
            else CheckResult("runtime", Status.WARN, "no runtime installed yet (installed: ${layout.installedRuntimes()})")
        },
        Check {
            val open = journal.incomplete()
            if (open.isEmpty()) CheckResult("journal", Status.OK, "no interrupted operations")
            else CheckResult("journal", Status.WARN, "interrupted: ${open.joinToString { "${it.name} (steps done: ${it.steps.size})" }}")
        },
        Check {
            val safe = store.load().bool(BootGuard.SAFE)
            if (safe) CheckResult("safe-mode", Status.WARN, "safe mode is on after repeated failed starts")
            else CheckResult("safe-mode", Status.OK, "off")
        },
    )
}
