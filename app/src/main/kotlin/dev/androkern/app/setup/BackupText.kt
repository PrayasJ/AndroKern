package dev.androkern.app.setup

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Thrown from a [CountingOut]/[CountingIn] when the user cancelled; the engine aborts its journal entry like for any I/O error. */
class BackupCancelled : IOException("Cancelled")

/** Counts the bytes that pass (for the progress line) and stops the stream when [cancelled] turns true. */
class CountingOut(out: OutputStream, private val onBytes: (Long) -> Unit, private val cancelled: () -> Boolean) : FilterOutputStream(out) {
    private var n = 0L
    override fun write(b: Int) { check(); out.write(b); n++; onBytes(n) }
    override fun write(b: ByteArray, off: Int, len: Int) { check(); out.write(b, off, len); n += len; onBytes(n) }
    private fun check() { if (cancelled()) throw BackupCancelled() }
}

class CountingIn(inp: InputStream, private val onBytes: (Long) -> Unit, private val cancelled: () -> Boolean) : FilterInputStream(inp) {
    private var n = 0L
    override fun read(): Int { if (cancelled()) throw BackupCancelled(); val r = `in`.read(); if (r >= 0) { n++; onBytes(n) }; return r }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (cancelled()) throw BackupCancelled()
        val r = `in`.read(b, off, len); if (r > 0) { n += r; onBytes(n) }; return r
    }
}

/** Texts of the backup and restore screens (design boards PhoneBackupFlow, TabletBackupFlow, TabletBackups). Pure, unit-tested. */
object BackupText {
    fun size(bytes: Long): String = if (bytes < 1_000_000) "${(bytes + 999) / 1000} KB" else "${bytes / 1_000_000} MB"

    /** "53 of 84 MB" when the total is known, otherwise "53 MB so far". */
    fun progress(done: Long, total: Long, restoring: Boolean): String =
        if (total >= 1_000_000 && done in 0..total) "${done / 1_000_000} of ${size(total)}"
        else if (total > 0 && done in 0..total) "${size(done)} of ${size(total)}"
        else "${size(done)} ${if (restoring) "read" else "so far"}"

    /** `a1b2c3…9f3e`, as on the saved screen. The full digest stays selectable below it. */
    fun shortSha(sha: String): String = if (sha.length <= 12) sha else "${sha.take(6)}…${sha.takeLast(4)}"

    /** "today", "yesterday", "13 days ago", "3 weeks ago", "2 months ago"; null when there never was a backup. */
    fun lastBackup(nowMs: Long, thenMs: Long): String? {
        if (thenMs <= 0) return null
        val days = ((nowMs - thenMs) / 86_400_000L).coerceAtLeast(0)
        return when {
            days == 0L -> "today"
            days == 1L -> "yesterday"
            days < 14 -> "$days days ago"
            days < 60 -> "${days / 7} weeks ago"
            else -> "${days / 30} months ago"
        }
    }

    class Failure(val title: String, val body: String)

    fun failure(restoring: Boolean, message: String): Failure =
        if (restoring) Failure("Restore failed", message)
        else Failure("Backup failed", "$message Nothing was changed on this device.")
}
