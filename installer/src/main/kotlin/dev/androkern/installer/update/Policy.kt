package dev.androkern.installer.update

/** Which version codes may be installed. Pure. */
object VersionPolicy {
    sealed class Decision {
        object UpToDate : Decision()
        data class Available(val manifest: ReleaseManifest) : Decision()
        /** Same or lower version code than installed (including a beta older than a stable): never offered. */
        data class Downgrade(val installed: Long, val offered: Long) : Decision()
        /** The installed version is older than this release's minimum-from: install an intermediate release first. */
        data class NeedsIntermediate(val installed: Long, val minFrom: Long) : Decision()
        data class WrongApp(val applicationId: String) : Decision()
    }

    fun decide(installedCode: Long, installedAppId: String, m: ReleaseManifest): Decision = when {
        m.applicationId != installedAppId -> Decision.WrongApp(m.applicationId)
        m.versionCode == installedCode -> Decision.UpToDate
        m.versionCode < installedCode -> Decision.Downgrade(installedCode, m.versionCode)
        installedCode < m.minFromVersionCode -> Decision.NeedsIntermediate(installedCode, m.minFromVersionCode)
        else -> Decision.Available(m)
    }
}

enum class UpdateMode(val id: String) {
    OFF("off"), NOTIFY("notify"), AUTO_DOWNLOAD("auto");
    companion object { fun parse(s: String?) = values().firstOrNull { it.id == s } ?: NOTIFY }
}

data class NetworkInfo(val online: Boolean, val metered: Boolean)

/** When to talk to GitHub and when to download. Pure; the clock is passed in. */
class CheckPolicy(
    val intervalMs: Long = 6 * 3_600_000L,
    val failureBackoffBaseMs: Long = 5 * 60_000L,
    val failureBackoffMaxMs: Long = 6 * 3_600_000L,
) {
    enum class Why { OK, DISABLED, TOO_SOON, RATE_LIMITED, BACKOFF, OFFLINE }
    data class Verdict(val allowed: Boolean, val why: Why, val retryAtMs: Long = 0)

    /**
     * [manual] (the user pressed "Check now") skips the interval but never a rate-limit block or being offline.
     * A last-check time in the future (clock set back) counts as due so the check cannot be stuck.
     */
    fun mayCheck(mode: UpdateMode, manual: Boolean, now: Long, lastCheckMs: Long, blockedUntilMs: Long, consecutiveFailures: Int, net: NetworkInfo): Verdict {
        if (mode == UpdateMode.OFF && !manual) return Verdict(false, Why.DISABLED)
        if (blockedUntilMs > now) return Verdict(false, Why.RATE_LIMITED, blockedUntilMs)
        if (!net.online) return Verdict(false, Why.OFFLINE)
        if (!manual) {
            val due = if (lastCheckMs <= 0 || lastCheckMs > now) now else lastCheckMs + intervalMs
            if (due > now) return Verdict(false, Why.TOO_SOON, due)
            val back = backoffMs(consecutiveFailures)
            if (back > 0 && lastCheckMs in 1..now && lastCheckMs + back > now) return Verdict(false, Why.BACKOFF, lastCheckMs + back)
        }
        return Verdict(true, Why.OK)
    }

    fun backoffMs(failures: Int): Long =
        if (failures <= 0) 0 else minOf(failureBackoffMaxMs, failureBackoffBaseMs shl minOf(failures - 1, 20))

    /** Automatic download only in auto mode, off metered networks unless the user allowed it. An explicit tap always may. */
    fun mayDownload(mode: UpdateMode, userInitiated: Boolean, allowMetered: Boolean, net: NetworkInfo): Boolean {
        if (!net.online) return false
        if (net.metered && !allowMetered && !userInitiated) return false
        return userInitiated || mode == UpdateMode.AUTO_DOWNLOAD
    }
}
