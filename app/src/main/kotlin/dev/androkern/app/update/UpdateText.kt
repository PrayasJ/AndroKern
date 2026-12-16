package dev.androkern.app.update

import dev.androkern.app.ui.StageState
import dev.androkern.installer.update.FailReason
import dev.androkern.installer.update.UpdateState

/** Texts and stage lists of the update screens (design boards PhoneUpdate, TabletUpdate, TabletUpdateStates). Pure, unit-tested. */
object UpdateText {
    fun size(bytes: Long): String = if (bytes < 1_000_000) "${(bytes + 999) / 1000} KB" else "${(bytes + 500_000) / 1_000_000} MB"

    /** The changelog as the "What is new" list: one entry per non-empty line, a leading bullet or dash removed, at most [max] lines. */
    fun bullets(changelog: String, max: Int = 8): List<String> =
        changelog.lineSequence().map { it.trim().trimStart('-', '*', '\u2022', '+').trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.take(max).toList()

    /** `9c1f\u2026e07a` from a long hex digest; short values are kept. */
    fun shortHash(h: String): String = if (h.length <= 12) h else "${h.take(4)}\u2026${h.takeLast(4)}"

    /** "expected 9c1f\u2026e07a \u00b7 got 41b8\u2026 2d5c" from the downloader's "sha256 mismatch: expected X, got Y", or null. */
    fun hashDetail(detail: String): String? {
        val m = Regex("""expected ([0-9a-fA-F]{8,64}), got ([0-9a-fA-F]{8,64})""").find(detail) ?: return null
        return "expected ${shortHash(m.groupValues[1])} \u00b7 got ${shortHash(m.groupValues[2])}"
    }

    enum class Kind { Verification, WrongKey, Waiting, Problem }

    class Failure(val kind: Kind, val title: String, val body: String, val mono: String? = null)

    fun failure(reason: FailReason, detail: String = "", pausedPercent: Int? = null): Failure = when (reason) {
        FailReason.BAD_HASH -> Failure(Kind.Verification, "This update failed verification",
            "The checksum does not match the published release. The file was deleted and nothing was installed.", hashDetail(detail))
        FailReason.BAD_APK -> Failure(Kind.Verification, "This update failed verification",
            "The file is not a valid app package. It was deleted and nothing was installed.")
        FailReason.WRONG_CERT -> Failure(Kind.WrongKey, "Signed by a different key",
            "Android requires an update to use the same signing key as the installed app. This file does not, so it was rejected and deleted.")
        FailReason.OFFLINE, FailReason.DOWNLOAD_INTERRUPTED -> Failure(Kind.Waiting, "Waiting for network",
            if (pausedPercent != null) "The update download paused at $pausedPercent%. It resumes from the same spot when you are back online."
            else "The update download paused. It resumes from the same spot when you are back online.")
        else -> Failure(Kind.Problem, "Update problem", reason.message + if (detail.isNotBlank()) "\n$detail" else "")
    }

    class Stage(val title: String, val state: StageState, val detail: String)

    /** The four lines of the "Checking the update" screen: download, checksum, signature, ready. Null when no download is under way or done. */
    fun stages(s: UpdateState): List<Stage>? {
        fun mk(m: dev.androkern.installer.update.ReleaseManifest, d: StageState, c: StageState, g: StageState, r: StageState, dl: String) = listOf(
            Stage("Download", d, dl),
            Stage("Checksum", c, "Comparing sha256 with the release"),
            Stage("Signature", g, "Must match the key of this app"),
            Stage("Ready to install", r, "Installed only if every check passes"),
        )
        return when (s) {
            is UpdateState.Downloading -> mk(s.manifest, StageState.Active, StageState.Pending, StageState.Pending, StageState.Pending,
                if (s.total > 0) "${size(s.done)} of ${size(s.total)} from GitHub Releases" else "${size(s.manifest.apkSize)} from GitHub Releases")
            is UpdateState.Verifying -> mk(s.manifest, StageState.Done, StageState.Active, StageState.Pending, StageState.Pending, "${size(s.manifest.apkSize)} from GitHub Releases")
            is UpdateState.Ready, is UpdateState.Installing -> {
                val m = (s as? UpdateState.Ready)?.manifest ?: (s as UpdateState.Installing).manifest
                mk(m, StageState.Done, StageState.Done, StageState.Done, if (s is UpdateState.Installing) StageState.Active else StageState.Done, "${size(m.apkSize)} from GitHub Releases")
            }
            else -> null
        }
    }
}
