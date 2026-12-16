package dev.androkern.installer.update

enum class FailReason(val message: String) {
    OFFLINE("No network connection."),
    RATE_LIMITED("GitHub is limiting requests from this network. Try again later."),
    SERVER_ERROR("The update server returned an error."),
    NO_RELEASE("No release was found."),
    CORRUPT_MANIFEST("The release information is damaged or incomplete, so the update was ignored."),
    NOT_CONFIGURED("This build has no update source configured."),
    DOWNGRADE("The release is not newer than the installed version, so it was refused."),
    NEEDS_INTERMEDIATE("This release cannot be installed directly from your version. Install the intermediate release first."),
    WRONG_APP("The release is for a different app."),
    LOW_STORAGE("Not enough free storage for the update."),
    DOWNLOAD_INTERRUPTED("The download was interrupted. It will resume where it stopped."),
    BAD_HASH("The downloaded file does not match its checksum and was deleted."),
    BAD_APK("The downloaded file is not a valid app package and was deleted."),
    WRONG_CERT("The update is not signed by the same key as the installed app and was deleted."),
    BUSY("An install, migration or backup is running. Update when it has finished."),
    NEEDS_PERMISSION("Allow AndroKern to install apps in Android settings first."),
    INSTALL_FAILED("Android could not install the update."),
    CANCELLED("Cancelled."),
}

sealed class UpdateState {
    object Idle : UpdateState()
    object Checking : UpdateState()
    object UpToDate : UpdateState()
    data class Available(val manifest: ReleaseManifest) : UpdateState()
    data class Downloading(val manifest: ReleaseManifest, val done: Long, val total: Long) : UpdateState()
    data class Verifying(val manifest: ReleaseManifest) : UpdateState()
    data class Ready(val manifest: ReleaseManifest) : UpdateState()
    data class Installing(val manifest: ReleaseManifest) : UpdateState()
    /** [manifest] is kept when the release is still a valid candidate, so the user can retry without checking again. */
    data class Failed(val reason: FailReason, val detail: String = "", val manifest: ReleaseManifest? = null) : UpdateState()
}

sealed class UpdateEvent {
    object CheckStarted : UpdateEvent()
    object CheckUpToDate : UpdateEvent()
    data class CheckFound(val manifest: ReleaseManifest) : UpdateEvent()
    data class CheckFailed(val reason: FailReason, val detail: String = "", val manifest: ReleaseManifest? = null) : UpdateEvent()
    data class DownloadStarted(val manifest: ReleaseManifest) : UpdateEvent()
    data class Progress(val done: Long, val total: Long) : UpdateEvent()
    object DownloadFinished : UpdateEvent()
    object Verified : UpdateEvent()
    object InstallStarted : UpdateEvent()
    data class Failure(val reason: FailReason, val detail: String = "") : UpdateEvent()
    object Dismiss : UpdateEvent()
}

/**
 * Pure transition function. [busy] is true while an install, migration or backup runs: then nothing that downloads,
 * verifies or installs may start (the event is ignored and the state stays), so an update can never kill those.
 * Illegal transitions are ignored, never thrown, because events arrive from worker threads and broadcasts.
 */
object UpdateMachine {
    fun reduce(s: UpdateState, e: UpdateEvent, busy: Boolean): UpdateState {
        val running = s is UpdateState.Checking || s is UpdateState.Downloading || s is UpdateState.Verifying || s is UpdateState.Installing
        return when (e) {
            UpdateEvent.CheckStarted -> if (running) s else UpdateState.Checking
            UpdateEvent.CheckUpToDate -> if (s is UpdateState.Checking) UpdateState.UpToDate else s
            is UpdateEvent.CheckFound -> if (s is UpdateState.Checking) UpdateState.Available(e.manifest) else s
            is UpdateEvent.CheckFailed -> if (s is UpdateState.Checking) UpdateState.Failed(e.reason, e.detail, e.manifest) else s
            is UpdateEvent.DownloadStarted ->
                if (busy || running || !(s is UpdateState.Available || s is UpdateState.Failed || s is UpdateState.Ready)) s
                else UpdateState.Downloading(e.manifest, 0, e.manifest.apkSize)
            is UpdateEvent.Progress -> if (s is UpdateState.Downloading) s.copy(done = e.done, total = e.total) else s
            UpdateEvent.DownloadFinished -> if (s is UpdateState.Downloading) UpdateState.Verifying(s.manifest) else s
            UpdateEvent.Verified -> if (s is UpdateState.Verifying) UpdateState.Ready(s.manifest) else s
            UpdateEvent.InstallStarted -> if (s is UpdateState.Ready && !busy) UpdateState.Installing(s.manifest) else s
            is UpdateEvent.Failure -> {
                val m = when (s) { is UpdateState.Downloading -> s.manifest; is UpdateState.Verifying -> s.manifest; is UpdateState.Installing -> s.manifest; is UpdateState.Ready -> s.manifest; is UpdateState.Available -> s.manifest; else -> null }
                // A bad file is gone; only transient failures keep the manifest so "retry" resumes.
                val keep = e.reason == FailReason.DOWNLOAD_INTERRUPTED || e.reason == FailReason.LOW_STORAGE || e.reason == FailReason.OFFLINE || e.reason == FailReason.INSTALL_FAILED || e.reason == FailReason.CANCELLED
                if (s is UpdateState.Idle || s is UpdateState.UpToDate) s else UpdateState.Failed(e.reason, e.detail, if (keep) m else null)
            }
            UpdateEvent.Dismiss -> when (s) { is UpdateState.Failed -> if (s.manifest != null) UpdateState.Available(s.manifest) else UpdateState.Idle; UpdateState.UpToDate -> UpdateState.Idle; else -> s }
        }
    }

    /** Whether the UI may offer "Download and install" in [s]. */
    fun canDownload(s: UpdateState, busy: Boolean) = !busy && (s is UpdateState.Available || s is UpdateState.Failed && s.manifest != null)
}
