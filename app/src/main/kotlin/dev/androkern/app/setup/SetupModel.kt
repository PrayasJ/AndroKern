package dev.androkern.app.setup

import dev.androkern.installer.InstallException
import dev.androkern.installer.InstallStage
import dev.androkern.installer.InsufficientSpaceException
import dev.androkern.installer.guest.LoginShell
import dev.androkern.installer.net.DiskFullException
import dev.androkern.installer.net.DownloadCancelledException

/** Why an install stopped, in the terms the design's state screens use (no space, offline, cancelled) plus a generic failure. */
sealed interface InstallFailure {
    /** "Not enough space": the pre-flight check or a full disk during the download. [haveMb] is what the device has free. */
    data class NoSpace(val needMb: Long?, val haveMb: Long?) : InstallFailure
    /** "Waiting for network": the download could not reach the server. [percent] is how far it got (null = not started). */
    data class Offline(val percent: Int?) : InstallFailure
    data object Cancelled : InstallFailure
    data class Other(val message: String) : InstallFailure
}

/** Pure logic behind the first-run screens (progress maths, labels, failure classification, the Powerlevel10k offer). Host-testable. */
object SetupModel {
    /** Rough share of the whole install each stage takes, used for the overall bar and the time left. Sums to 100. */
    val STAGE_WEIGHT: Map<InstallStage, Int> = mapOf(
        InstallStage.PREFLIGHT to 1, InstallStage.DOWNLOAD to 24, InstallStage.EXTRACT to 14, InstallStage.CONFIGURE to 3,
        InstallStage.PACKAGES to 34, InstallStage.ACCOUNT to 2, InstallStage.SHELL to 20, InstallStage.FINALIZE to 2,
    )

    /** Overall progress 0..1: finished stages plus [stageFraction] (0..1, or null if unknown) of the running one. */
    fun overallFraction(finished: Collection<InstallStage>, current: InstallStage?, stageFraction: Float?): Float {
        val total = STAGE_WEIGHT.values.sum().toFloat()
        val done = finished.toSet().sumOf { STAGE_WEIGHT[it] ?: 0 }.toFloat()
        val part = if (current != null && current !in finished) (STAGE_WEIGHT[current] ?: 0) * (stageFraction ?: 0f).coerceIn(0f, 1f) else 0f
        return ((done + part) / total).coerceIn(0f, 1f)
    }

    /** Whole minutes left (at least 1), or null while there is too little to go on (under 5% done or under 15 s elapsed). */
    fun etaMinutes(elapsedMs: Long, fraction: Float): Int? {
        if (fraction < 0.05f || elapsedMs < 15_000 || fraction >= 1f) return null
        val remainingMs = elapsedMs * (1f - fraction) / fraction
        return Math.ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
    }

    /** "Step 5 of 8 · about 2 minutes left" (the time part only when known). */
    fun stepLine(step: Int, total: Int, etaMin: Int?): String {
        val base = "Step ${step.coerceIn(1, total)} of $total"
        return when (etaMin) { null -> base; 1 -> "$base · about 1 minute left"; else -> "$base · about $etaMin minutes left" }
    }

    /** The stage name as the design words it; the shell stage names the chosen shell. */
    fun stageTitle(stage: InstallStage, shell: LoginShell?): String =
        if (stage == InstallStage.SHELL) "Setting up ${if (shell == LoginShell.BASH) "bash" else "zsh"}" else stage.title

    /** The line under a stage: what it installs, what it found, or its byte progress while it runs. */
    fun stageDetail(stage: InstallStage, shell: LoginShell?, finished: Boolean, running: Boolean, freeBytes: Long, bytesDone: Long, bytesTotal: Long): String? = when (stage) {
        InstallStage.PREFLIGHT -> if (finished && freeBytes > 0) "${gb(freeBytes)} free" else null
        InstallStage.DOWNLOAD -> when {
            running && bytesTotal > 0 -> "${bytesDone / 1_000_000} of ${bytesTotal / 1_000_000} MB"
            finished && bytesTotal > 0 -> "${bytesTotal / 1_000_000} MB, verified"
            else -> "About 30 MB, checksum verified"
        }
        InstallStage.PACKAGES -> if (shell == LoginShell.BASH) "git, curl, sudo" else "git, curl, zsh, fzf"
        InstallStage.SHELL -> if (shell == LoginShell.BASH) null else "Oh My Zsh, plugins, Powerlevel10k"
        else -> null
    }

    /** "1.8 GB" for sizes of a gigabyte and up, otherwise whole megabytes. */
    fun gb(bytes: Long): String = if (bytes >= 1_000_000_000L) "%.1f GB".format(java.util.Locale.US, bytes / 1e9) else "${bytes / 1_000_000} MB"

    /** Maps what the installer threw to a state the UI can explain. Looks through wrapped causes. */
    fun classify(t: Throwable, bytesDone: Long, bytesTotal: Long, freeMb: Long? = null): InstallFailure {
        val chain = generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(8).toList()
        chain.filterIsInstance<InsufficientSpaceException>().firstOrNull()?.let { return InstallFailure.NoSpace(it.neededMb, it.availableMb) }
        if (chain.any { it is DiskFullException }) return InstallFailure.NoSpace(null, freeMb)
        if (chain.any { it is DownloadCancelledException } || (t is InstallException && t.message?.endsWith("cancelled") == true)) return InstallFailure.Cancelled
        val download = chain.filterIsInstance<InstallException>().firstOrNull()?.stage == InstallStage.DOWNLOAD
        if (download && chain.any { it is java.net.UnknownHostException || it is java.net.SocketException || it is java.net.SocketTimeoutException }) {
            return InstallFailure.Offline(if (bytesTotal > 0) (bytesDone * 100 / bytesTotal).toInt().coerceIn(0, 99) else null)
        }
        return InstallFailure.Other(t.message ?: t.javaClass.simpleName)
    }

    /** Storage row of the welcome screen: enough, or too little for the base system. */
    fun storageEnough(freeMb: Long, needMb: Long) = freeMb >= needMb

    /** Welcome-screen pill text for the three rows. */
    fun notificationsLabel(granted: Boolean) = if (granted) "Allowed" else "Needed"
    fun batteryLabel(unrestricted: Boolean) = if (unrestricted) "Allowed" else "Recommended"
    fun storageLabel(enough: Boolean) = if (enough) "Enough" else "Low"

    /** State-store key that remembers the Powerlevel10k wizard was offered, so it is offered once. */
    const val P10K_OFFERED_KEY = "shell.p10k_offered"

    /** Offer the Powerlevel10k wizard once, for zsh accounts that have not been asked and have no prompt config yet. */
    fun shouldOfferP10k(shell: String?, alreadyOffered: Boolean, hasP10kConfig: Boolean) = shell == "zsh" && !alreadyOffered && !hasP10kConfig

    /** The line typed into the terminal when the user accepts the offer. */
    fun p10kCommand(wizard: String): String = wizard.trim() + "\n"
}
