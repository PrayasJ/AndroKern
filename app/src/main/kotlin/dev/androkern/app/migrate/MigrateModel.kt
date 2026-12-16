package dev.androkern.app.migrate

import dev.androkern.installer.migrate.DeviceInfo
import dev.androkern.installer.migrate.FailCode
import dev.androkern.installer.migrate.Inventory
import dev.androkern.installer.migrate.Outcome
import dev.androkern.installer.migrate.PlanSummary
import dev.androkern.installer.migrate.RefuseCode
import dev.androkern.installer.migrate.RejectCode
import dev.androkern.installer.migrate.Selection
import dev.androkern.installer.migrate.Estimate

enum class Role { Sender, Receiver }

/** Which screen of the flow is showing (design boards PhoneMigrate*). */
enum class Step { ChooseRole, SendWaiting, ReceiveEntry, Connecting, Confirm, Choose, WaitingForChoice, PlanAsk, Progress, Interrupted, Done, Error }

enum class ErrorKind { Retry, UpdateApp, NewCode, NoSpace, Network, Other }

/** Texts for the error screens, derived from the engine's outcome (pure, tested). */
class ErrorInfo(val kind: ErrorKind, val title: String, val body: String, val needed: Long = 0, val free: Long = 0)

/** Everything the screens show. One immutable value; the controller replaces it on every event. */
data class MigrateUi(
    val step: Step = Step.ChooseRole,
    val role: Role? = null,
    val peer: DeviceInfo? = null,
    val words: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val code: String = "", val qr: String = "", val address: String = "", val secondsLeft: Long = 0,
    val inventory: Inventory? = null, val selection: Selection? = null,
    val plan: PlanSummary? = null, val space: Estimate.Space? = null,
    val done: Long = 0, val total: Long = 0, val bytesPerSecond: Long = 0, val paused: Boolean = false, val peerPaused: Boolean = false,
    val localConfirmed: Boolean = false,
    val reconnectAttempt: Int = 0,
    val error: ErrorInfo? = null,
    val keptPrevious: List<String> = emptyList(),
    val discovered: List<Found> = emptyList(),
    /** Wall-clock stamps (set by [stamped]) for the "4.0 GB in 5 min 41 s" line of the done screen. */
    val startedMs: Long = 0, val finishedMs: Long = 0,
) {
    private val carry get() = setOf(Step.Progress, Step.Interrupted, Step.Done, Step.Error)
    val percent: Int get() = fraction?.let { (it * 100).toInt() } ?: 0
    val durationSeconds: Long get() = if (startedMs > 0 && finishedMs >= startedMs) (finishedMs - startedMs) / 1000 else -1

    /** This value as the next state after [prev]: remembers when the transfer started and when it finished. */
    fun stamped(prev: MigrateUi, now: Long): MigrateUi {
        var n = if (startedMs == 0L && step in carry) copy(startedMs = prev.startedMs) else this
        if (n.step == Step.Progress && n.startedMs == 0L) n = n.copy(startedMs = now)
        if (n.step == Step.Done && n.finishedMs == 0L) n = n.copy(finishedMs = now)
        return n
    }

    val fraction: Float? get() = if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
    val etaSeconds: Long get() = if (bytesPerSecond > 0) (total - done + bytesPerSecond - 1) / bytesPerSecond else -1
}

object MigrateText {
    fun size(bytes: Long): String = when {
        bytes < 1_000 -> "$bytes B"
        bytes < 1_000_000 -> "${(bytes + 500) / 1000} KB"
        bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1e6)
        else -> "%.2f GB".format(bytes / 1e9)
    }

    fun eta(seconds: Long): String = when {
        seconds < 0 -> "calculating"
        seconds < 60 -> "$seconds s left"
        seconds < 3600 -> "${(seconds + 30) / 60} min left"
        else -> "${seconds / 3600} h ${(seconds % 3600 + 30) / 60} min left"
    }

    /** "5 min 41 s", "41 s", "1 h 2 min"; "" when unknown. */
    fun duration(seconds: Long): String = when {
        seconds < 0 -> ""
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
        else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    }

    /** "4.00 GB in 5 min 41 s · checksum verified". */
    fun doneLine(bytes: Long, seconds: Long): String = size(bytes) + (if (seconds >= 0) " in ${duration(seconds)}" else "") + " · checksum verified"

    /** "41%  38 MB/s" or "41%  paused". */
    fun speedLine(percent: Int, paused: Boolean, bps: Long): String = "$percent%" + if (paused) "  paused" else if (bps > 0) "  ${speed(bps)}" else ""

    fun speed(bps: Long): String = if (bps <= 0) "" else "${size(bps)}/s"

    fun clock(secondsLeft: Long): String = "%d:%02d".format(secondsLeft / 60, secondsLeft % 60)

    fun words(w: List<String>) = w.joinToString("-")

    /** The sentence at the top of the confirm screen. */
    fun checkLine(sender: String, receiver: String, w: List<String>) = "$sender to $receiver: check that both show ${words(w)}"

    /** Maps how a run ended to an error screen, or null when no error screen applies (done, or the user's own cancel). */
    fun errorFor(o: Outcome): ErrorInfo? = when (o) {
        Outcome.Done -> null
        is Outcome.Cancelled -> if (o.byPeer) ErrorInfo(ErrorKind.Retry, "The other device cancelled", "Nothing was changed on either device.") else null
        is Outcome.Dropped -> ErrorInfo(ErrorKind.Network, "Connection lost", o.detail.replaceFirstChar { it.uppercase() } + ". Both devices must stay on the same Wi-Fi.")
        is Outcome.Rejected -> when (o.code) {
            RejectCode.WRONG_CODE -> ErrorInfo(ErrorKind.Retry, "That code is not right", "The code did not match. After 3 wrong tries the pairing locks, and a new code is needed. ${if (o.remaining == 1) "1 try" else "${o.remaining} tries"} left.")
            RejectCode.EXPIRED -> ErrorInfo(ErrorKind.NewCode, "The code expired", "Codes last 2 minutes so nobody can use an old one. Start again on the old device to get a new code.")
            RejectCode.LOCKED -> ErrorInfo(ErrorKind.NewCode, "Too many wrong tries", "This session is locked. Start again on the old device for a new code.")
            RejectCode.USED -> ErrorInfo(ErrorKind.NewCode, "This code was already used", "Start again on the old device for a new code.")
            RejectCode.INCOMPATIBLE -> ErrorInfo(ErrorKind.UpdateApp, "Update the app on the new device first", o.detail + " Nothing was sent.")
            RejectCode.PLAN_CHANGED -> ErrorInfo(ErrorKind.Retry, "The files changed", "Start the transfer again so both devices agree on what to move.")
            RejectCode.UNKNOWN_SESSION, RejectCode.BAD_PROOF -> ErrorInfo(ErrorKind.NewCode, "Could not continue", "Start again with a new code.")
        }
        is Outcome.Refused -> when (o.code) {
            RefuseCode.NO_SPACE -> ErrorInfo(ErrorKind.NoSpace, "Not enough space on the new device", "The new device needs ${size((o.needed - o.free).coerceAtLeast(0))} more. Free some space, or send less: leave out the installed system and reinstall the package list instead, or skip some folders.", o.needed, o.free)
            RefuseCode.DECLINED -> ErrorInfo(ErrorKind.Retry, "The other device declined", "Nothing was changed.")
            RefuseCode.INCOMPATIBLE -> ErrorInfo(ErrorKind.UpdateApp, "Not compatible", o.detail)
        }
        is Outcome.Failed -> when (o.code) {
            FailCode.TAMPERED -> ErrorInfo(ErrorKind.Retry, "Data was modified on the way", "A piece of the transfer failed its check and was rejected. Nothing was changed on the new device. If this repeats, try another network.")
            FailCode.CHECKSUM -> ErrorInfo(ErrorKind.Retry, "The data did not verify", "The received data did not match its checksum, so it was not used. Nothing was changed.")
            FailCode.SWAP -> ErrorInfo(ErrorKind.Retry, "Could not put the data in place", o.detail)
            FailCode.EXTRACT -> ErrorInfo(ErrorKind.Retry, "Could not unpack the data", o.detail)
            FailCode.INCOMPATIBLE -> ErrorInfo(ErrorKind.UpdateApp, "Not compatible", o.detail)
            FailCode.PEER -> ErrorInfo(ErrorKind.Retry, "The other device reported a problem", o.detail)
            FailCode.PROTOCOL, FailCode.IO -> ErrorInfo(ErrorKind.Other, "Something went wrong", o.detail)
        }
    }
}
