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
class ErrorInfo(val kind: ErrorKind, val title: String, val body: String)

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
) {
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
            RejectCode.WRONG_CODE -> ErrorInfo(ErrorKind.Retry, "Wrong code", "That code does not match. ${if (o.remaining == 1) "1 try" else "${o.remaining} tries"} left before this session locks.")
            RejectCode.EXPIRED -> ErrorInfo(ErrorKind.NewCode, "The code expired", "Codes work for about 2 minutes. Start again on the old device for a new one.")
            RejectCode.LOCKED -> ErrorInfo(ErrorKind.NewCode, "Too many wrong tries", "This session is locked. Start again on the old device for a new code.")
            RejectCode.USED -> ErrorInfo(ErrorKind.NewCode, "This code was already used", "Start again on the old device for a new code.")
            RejectCode.INCOMPATIBLE -> ErrorInfo(ErrorKind.UpdateApp, "Update the app first", o.detail)
            RejectCode.PLAN_CHANGED -> ErrorInfo(ErrorKind.Retry, "The files changed", "Start the transfer again so both devices agree on what to move.")
            RejectCode.UNKNOWN_SESSION, RejectCode.BAD_PROOF -> ErrorInfo(ErrorKind.NewCode, "Could not continue", "Start again with a new code.")
        }
        is Outcome.Refused -> when (o.code) {
            RefuseCode.NO_SPACE -> ErrorInfo(ErrorKind.NoSpace, "Not enough space on the new device", "It needs about ${size(o.needed)} free and has ${size(o.free)}. Free some space or choose less, then try again.")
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
