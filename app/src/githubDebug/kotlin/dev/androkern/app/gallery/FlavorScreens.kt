package dev.androkern.app.gallery

import androidx.compose.runtime.remember
import dev.androkern.app.home.UpdatesCard
import dev.androkern.app.update.UpdateController
import dev.androkern.installer.update.Channel
import dev.androkern.installer.update.FailReason
import dev.androkern.installer.update.ReleaseManifest
import dev.androkern.installer.update.UpdateMode
import dev.androkern.installer.update.UpdateState

/** The github flavor's in-app updater card, in every state of docs/PHASE7B-UPDATE.md. Found by reflection from [GalleryRegistry]. */
object FlavorScreens {
    private val manifest = ReleaseManifest(1, "dev.androkern", "0.2.0", 2, 1, Channel.STABLE,
        "- Look Studio: pick the desktop theme\n- New apps: Zed, Cursor, VS Code\n- Fixes for tablets in portrait", "androkern-0.2.0.apk", "ab".repeat(32), 42_300_000L, "cd".repeat(32))

    private fun card(id: String, title: String, fake: String, state: UpdateState, mode: UpdateMode = UpdateMode.NOTIFY, channel: Channel = Channel.STABLE, checked: Long = 0L, script: (suspend GalleryScript.() -> Unit)? = null) =
        GalleryScreen(id, "Updates (github)", title, "PhoneUpdate", "github/home/UpdatesCard.kt", fake, script = script) {
            remember {
                // One controller per process (the status receiver needs that); every screen sets its state before drawing.
                UpdateController.get(fakes.ctx, fakes.layout).also { it.poke("state", state); it.poke("mode", mode); it.poke("channel", channel); it.poke("lastCheckedMs", checked) }
            }
            Page { UpdatesCard(fakes.layout) }
        }

    @JvmStatic fun screens(): List<GalleryScreen> = listOf(
        card("update.idle", "Idle, never checked", "UpdateState.Idle", UpdateState.Idle),
        card("update.checking", "Checking", "Checking", UpdateState.Checking, checked = System.currentTimeMillis() - 3_600_000),
        card("update.uptodate", "Up to date", "UpToDate", UpdateState.UpToDate, checked = System.currentTimeMillis()),
        card("update.available", "Update available", "Available with changelog", UpdateState.Available(manifest), checked = System.currentTimeMillis()),
        card("update.available-beta", "Available, beta, auto-download", "Beta channel, AUTO_DOWNLOAD", UpdateState.Available(manifest), UpdateMode.AUTO_DOWNLOAD, Channel.BETA),
        card("update.downloading", "Downloading", "31 of 42 MB", UpdateState.Downloading(manifest, 31_000_000L, 42_300_000L)),
        card("update.downloading-unknown", "Downloading, size unknown", "total 0", UpdateState.Downloading(manifest, 0, 0)),
        card("update.verifying", "Verifying", "Verifying", UpdateState.Verifying(manifest)),
        card("update.ready", "Ready to install", "Ready", UpdateState.Ready(manifest)),
        card("update.installing", "Installing", "Installing", UpdateState.Installing(manifest)),
        card("update.fail-offline", "Failed: offline (paused)", "OFFLINE with manifest", UpdateState.Failed(FailReason.OFFLINE, "", manifest)),
        card("update.fail-hash", "Failed: checksum", "BAD_HASH", UpdateState.Failed(FailReason.BAD_HASH, "expected abababab, got 12345678", manifest)),
        card("update.fail-cert", "Failed: wrong signing key", "WRONG_CERT", UpdateState.Failed(FailReason.WRONG_CERT)),
        card("update.fail-apk", "Failed: not a valid package", "BAD_APK", UpdateState.Failed(FailReason.BAD_APK, "", manifest)),
        card("update.fail-ratelimit", "Failed: rate limited", "RATE_LIMITED", UpdateState.Failed(FailReason.RATE_LIMITED)),
        card("update.fail-storage", "Failed: low storage", "LOW_STORAGE", UpdateState.Failed(FailReason.LOW_STORAGE, "", manifest)),
    )
}
