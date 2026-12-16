package dev.androkern.installer

/**
 * Builds the text a user can choose to share when something goes wrong. It contains only: app and device facts,
 * the doctor report, the state keys and the tail of the local log, all redacted. It is never sent automatically.
 */
object BugReport {
    fun build(
        facts: Map<String, String>,
        doctor: Report?,
        state: AppState?,
        logTail: String,
    ): String = Redactor.redact(buildString {
        appendLine("AndroKern report")
        appendLine("This text was generated on your device and was NOT sent anywhere. Review it before sharing.")
        appendLine()
        appendLine("== Environment")
        for ((k, v) in facts) appendLine("$k: $v")
        appendLine()
        appendLine("== Doctor")
        appendLine(doctor?.toText() ?: "(not available)")
        appendLine()
        appendLine("== State (schema ${state?.schema ?: "?"})")
        state?.values?.toSortedMap()?.forEach { (k, v) -> appendLine("$k=${if (k.startsWith("account.")) "<hidden>" else v}") }
        appendLine()
        appendLine("== Log (newest last)")
        appendLine(logTail.ifBlank { "(empty)" })
    })
}
