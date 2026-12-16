package dev.androkern.installer.update

import dev.androkern.installer.net.ChecksumMismatchException
import dev.androkern.installer.net.DownloadCancelledException
import dev.androkern.installer.net.DownloadException
import dev.androkern.installer.net.Downloader
import java.io.File

/** Verified, resumable APK fetch. The default wraps the app's [Downloader] (sha256 + size, atomic finish). */
fun interface ApkFetcher {
    fun fetch(url: String, dest: File, sha256: String, size: Long, progress: (Long, Long) -> Unit, cancelled: () -> Boolean)
}

class DownloaderApkFetcher(private val d: Downloader = Downloader()) : ApkFetcher {
    override fun fetch(url: String, dest: File, sha256: String, size: Long, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) =
        d.download(url, dest, sha256, size, progress, cancelled)
}

/** Android side of the install (PackageInstaller). The outcome comes back later through [UpdateEngine.onInstallResult]. */
interface UpdateInstaller {
    /** True if "install unknown apps" is granted for this app. */
    fun canInstall(): Boolean
    fun install(apk: File, manifest: ReleaseManifest)
}

class UpdateEngine(
    private val source: UpdateSource?,
    private val appId: String,
    private val installed: () -> ApkFacts,
    private val prefs: UpdatePrefs,
    private val http: UpdateHttp,
    private val cache: ResponseCache,
    private val fetcher: ApkFetcher,
    private val apkFacts: (File) -> ApkFacts?,
    private val installer: UpdateInstaller,
    private val dir: File,
    private val freeBytes: (File) -> Long,
    private val busy: () -> Boolean,
    private val network: () -> NetworkInfo,
    private val now: () -> Long,
    private val policy: CheckPolicy = CheckPolicy(),
    private val onState: (UpdateState) -> Unit = {},
) {
    @Volatile var state: UpdateState = UpdateState.Idle; private set
    @Volatile private var cancel = false

    private fun fire(e: UpdateEvent): UpdateState = synchronized(this) {
        state = UpdateMachine.reduce(state, e, busy()); onState(state); state
    }

    fun dir() = dir
    fun apkFile(m: ReleaseManifest) = File(dir, "androkern-${m.versionCode}.apk")

    fun cancelDownload() { cancel = true }
    fun dismiss() { fire(UpdateEvent.Dismiss) }

    /** Result of a scheduler-driven [check] that was not allowed to run. */
    fun verdict(manual: Boolean): CheckPolicy.Verdict =
        policy.mayCheck(prefs.mode, manual, now(), prefs.lastCheckMs, prefs.blockedUntilMs, prefs.failures, network())

    /** One check against GitHub, honoring the schedule. Blocking: call from a worker thread. */
    fun check(manual: Boolean): UpdateState {
        val src = source ?: run { fire(UpdateEvent.CheckStarted); return fire(UpdateEvent.CheckFailed(FailReason.NOT_CONFIGURED)) }
        val v = verdict(manual)
        if (!v.allowed) {
            // Not an error for the scheduler; for a manual check the reason is shown.
            if (manual) { fire(UpdateEvent.CheckStarted); fire(UpdateEvent.CheckFailed(when (v.why) {
                CheckPolicy.Why.RATE_LIMITED -> FailReason.RATE_LIMITED; CheckPolicy.Why.OFFLINE -> FailReason.OFFLINE; else -> FailReason.OFFLINE }, "retry at ${v.retryAtMs}")) }
            return state
        }
        if (fire(UpdateEvent.CheckStarted) !is UpdateState.Checking) return state
        val t = now()
        val channel = prefs.channel
        val fetcher = ReleaseFetcher(http, cache, now)

        fun fail(reason: FailReason, detail: String = "", countFailure: Boolean = true): UpdateState {
            prefs.lastCheckMs = t
            if (countFailure) prefs.failures = prefs.failures + 1
            return fire(UpdateEvent.CheckFailed(reason, detail))
        }

        val listing = when (val r = fetcher.fetch(src.urlFor(channel))) {
            is FetchResult.Ok -> r.body
            is FetchResult.RateLimited -> { prefs.blockedUntilMs = r.retryAtMs; return fail(FailReason.RATE_LIMITED, "", countFailure = false) }
            FetchResult.NotFound -> return fail(FailReason.NO_RELEASE, countFailure = false)
            FetchResult.Offline -> return fail(FailReason.OFFLINE)
            is FetchResult.Failed -> return fail(FailReason.SERVER_ERROR, r.message)
        }
        val release = try { GitHubReleases.pickAssets(GitHubReleases.candidates(listing, channel)) }
            catch (e: JsonException) { return fail(FailReason.CORRUPT_MANIFEST, e.message ?: "") }
        if (release == null) return fail(FailReason.NO_RELEASE, countFailure = false)
        val manifestAsset = release.asset(ReleaseManifest.FILE_NAME)!!

        val manifestText = when (val r = fetcher.fetch(manifestAsset.url, 100_000)) {
            is FetchResult.Ok -> r.body
            is FetchResult.RateLimited -> { prefs.blockedUntilMs = r.retryAtMs; return fail(FailReason.RATE_LIMITED, "", countFailure = false) }
            FetchResult.NotFound -> return fail(FailReason.CORRUPT_MANIFEST, "manifest asset missing")
            FetchResult.Offline -> return fail(FailReason.OFFLINE)
            is FetchResult.Failed -> return fail(FailReason.SERVER_ERROR, r.message)
        }
        val m = try { ReleaseManifest.parse(manifestText) } catch (e: JsonException) { return fail(FailReason.CORRUPT_MANIFEST, e.message ?: "") }
        // The manifest must agree with the release: the APK it names exists with the announced size, and a stable
        // channel never takes a manifest that calls itself beta.
        val apk = release.asset(m.apkName)
        if (apk == null || apk.size != m.apkSize) return fail(FailReason.CORRUPT_MANIFEST, "apk asset does not match manifest")
        if (channel == Channel.STABLE && m.channel != Channel.STABLE) return fail(FailReason.CORRUPT_MANIFEST, "channel mismatch")

        prefs.lastCheckMs = t; prefs.failures = 0; prefs.blockedUntilMs = 0
        return when (val d = VersionPolicy.decide(installed().versionCode, appId, m)) {
            VersionPolicy.Decision.UpToDate -> fire(UpdateEvent.CheckUpToDate)
            is VersionPolicy.Decision.Available -> { urls[m.versionCode] = apk.url; fire(UpdateEvent.CheckFound(m)) }
            is VersionPolicy.Decision.Downgrade -> fire(UpdateEvent.CheckUpToDate) // never offered; e.g. a beta build installed while stable is older
            is VersionPolicy.Decision.NeedsIntermediate -> fire(UpdateEvent.CheckFailed(FailReason.NEEDS_INTERMEDIATE, "installed ${d.installed}, needs at least ${d.minFrom}"))
            is VersionPolicy.Decision.WrongApp -> fire(UpdateEvent.CheckFailed(FailReason.WRONG_APP, d.applicationId))
        }
    }

    private val urls = HashMap<Long, String>()

    /** Downloads and verifies the APK of [m] (resuming a partial file). Blocking. */
    fun download(m: ReleaseManifest, userInitiated: Boolean): UpdateState {
        val url = urls[m.versionCode] ?: return fire(UpdateEvent.Failure(FailReason.NO_RELEASE, "check again"))
        if (busy()) return state // nothing started; the UI disables the button while busy
        if (!policy.mayDownload(prefs.mode, userInitiated, prefs.allowMetered, network())) {
            return if (network().online) state else fire(UpdateEvent.Failure(FailReason.OFFLINE))
        }
        if (fire(UpdateEvent.DownloadStarted(m)) !is UpdateState.Downloading) return state
        cancel = false
        val out = apkFile(m)
        dir.mkdirs()
        val part = File(out.path + ".part")
        val needed = (m.apkSize - (if (part.isFile) part.length() else 0L)) + m.apkSize + 64L * 1024 * 1024
        if (!out.isFile && freeBytes(dir) < needed) return fire(UpdateEvent.Failure(FailReason.LOW_STORAGE, "need ${needed / 1_000_000} MB free"))
        try {
            fetcher.fetch(url, out, m.apkSha256, m.apkSize, { d, t -> fire(UpdateEvent.Progress(d, t)) }, { cancel })
        } catch (e: ChecksumMismatchException) {
            out.delete(); return fire(UpdateEvent.Failure(FailReason.BAD_HASH, e.message ?: ""))
        } catch (e: DownloadCancelledException) {
            return fire(UpdateEvent.Failure(FailReason.CANCELLED))
        } catch (e: DownloadException) {
            return fire(UpdateEvent.Failure(FailReason.DOWNLOAD_INTERRUPTED)) // no detail: it is an internal exception text, not something to show
        } catch (e: java.io.IOException) {
            return fire(UpdateEvent.Failure(FailReason.DOWNLOAD_INTERRUPTED))
        }
        fire(UpdateEvent.DownloadFinished)
        return verifyFile(m, out)
    }

    private fun verifyFile(m: ReleaseManifest, f: File): UpdateState {
        val facts = apkFacts(f)
        if (facts == null) { f.delete(); return fire(UpdateEvent.Failure(FailReason.BAD_APK)) }
        return when (val r = ApkVerifier.verify(facts, installed(), m)) {
            ApkVerifier.Result.Ok -> fire(UpdateEvent.Verified)
            is ApkVerifier.Result.Rejected -> {
                f.delete()
                val reason = when (r.reason) {
                    ApkVerifier.Reason.WRONG_CERT, ApkVerifier.Reason.MANIFEST_CERT_MISMATCH, ApkVerifier.Reason.NO_SIGNATURE -> FailReason.WRONG_CERT
                    ApkVerifier.Reason.DOWNGRADE -> FailReason.DOWNGRADE
                    ApkVerifier.Reason.WRONG_PACKAGE -> FailReason.WRONG_APP
                    ApkVerifier.Reason.WRONG_VERSION -> FailReason.BAD_APK
                }
                fire(UpdateEvent.Failure(reason, r.detail))
            }
        }
    }

    enum class InstallStart { STARTED, BUSY, NOT_READY, NEEDS_PERMISSION, FILE_CHANGED }

    /**
     * Hands the verified APK to Android. Re-checks the file (hash, signer) first: the file sits in private storage, but
     * the gap between "ready" and "tap" can be long. The outcome arrives later in [onInstallResult].
     */
    fun install(): InstallStart {
        val s = state as? UpdateState.Ready ?: return InstallStart.NOT_READY
        if (busy()) return InstallStart.BUSY
        if (!installer.canInstall()) return InstallStart.NEEDS_PERMISSION // state stays Ready; the UI opens Android's grant screen
        val f = apkFile(s.manifest)
        if (!f.isFile || Downloader.sha256Of(f) != s.manifest.apkSha256 || apkFacts(f)?.let { ApkVerifier.verify(it, installed(), s.manifest) } != ApkVerifier.Result.Ok) {
            f.delete(); fire(UpdateEvent.Failure(FailReason.BAD_HASH, "file changed after verification")); return InstallStart.FILE_CHANGED
        }
        if (fire(UpdateEvent.InstallStarted) !is UpdateState.Installing) return InstallStart.BUSY
        installer.install(f, s.manifest)
        return InstallStart.STARTED
    }

    /** From the PackageInstaller status receiver. On success the process is usually killed before this is called. */
    fun onInstallResult(success: Boolean, message: String) {
        if (success) { fire(UpdateEvent.Dismiss); state = UpdateState.Idle; onState(state) }
        else fire(UpdateEvent.Failure(FailReason.INSTALL_FAILED, message))
    }

    /** Deletes downloaded APKs that are not newer than the installed version (after a successful update, or stale ones). */
    fun cleanup() {
        val have = installed().versionCode
        dir.listFiles()?.forEach { f ->
            val code = Regex("""androkern-(\d+)\.apk(\.part)?""").matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull() ?: return@forEach
            if (code <= have) f.delete()
        }
    }
}
