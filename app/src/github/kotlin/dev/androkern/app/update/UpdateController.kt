package dev.androkern.app.update

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.app.BuildConfig
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.net.Downloader
import dev.androkern.installer.update.ApkFetcher
import dev.androkern.installer.update.Channel
import dev.androkern.installer.update.DownloaderApkFetcher
import dev.androkern.installer.update.FileResponseCache
import dev.androkern.installer.update.HttpUrlUpdateHttp
import dev.androkern.installer.update.NetworkInfo
import dev.androkern.installer.update.ReleaseManifest
import dev.androkern.installer.update.UpdateEngine
import dev.androkern.installer.update.UpdateMode
import dev.androkern.installer.update.UpdatePrefs
import dev.androkern.installer.update.UpdateSource
import dev.androkern.installer.update.UpdateState
import java.io.File

/**
 * Compose-facing wrapper of [UpdateEngine]. One instance per process ([current]) so the PackageInstaller status
 * receiver can reach it. All network and disk work runs on one worker thread at a time.
 */
class UpdateController private constructor(context: Context, layout: Layout) {
    private val app = context.applicationContext
    private val journal = Journal(layout.journalFile)
    val prefs = UpdatePrefs(layout)
    /**
     * Developer override (debuggable builds only): a base URL such as `http://127.0.0.1:8099` in `<data root>/state/update-base.override`
     * serves the GitHub API and release assets from a local test server (use `adb reverse`). The URLs the updater builds and
     * validates stay the real GitHub ones; only the connection is redirected, so every trust check still runs.
     */
    private val testBase: String? =
        if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) null
        else File(layout.state, "update-base.override").takeIf { it.isFile }?.readText()?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http://127.0.0.1") || it.startsWith("http://localhost") }
    private fun rewrite(url: String): String =
        if (testBase == null) url else url.replaceFirst("https://api.github.com", testBase).replaceFirst("https://github.com", testBase)
    val overridden: Boolean get() = testBase != null
    val source: UpdateSource? = UpdateSource.parse(BuildConfig.UPDATE_REPO) ?: if (testBase != null) UpdateSource("test", "test") else null
    private val installer = PackageInstallerUpdater(app)

    var state: UpdateState by mutableStateOf(UpdateState.Idle); private set
    var lastCheckedMs by mutableLongStateOf(prefs.lastCheckMs); private set
    var mode by mutableStateOf(prefs.mode); private set
    var channel by mutableStateOf(prefs.channel); private set
    var allowMetered by mutableStateOf(prefs.allowMetered); private set
    private val working = java.util.concurrent.atomic.AtomicBoolean(false)

    /** An install, migration or backup is mid-way (they all journal). A crashed one blocks updating until it is resumed or finished: safe over convenient. */
    fun busy(): Boolean = try { journal.incomplete().isNotEmpty() } catch (_: Exception) { true }

    private val engine = UpdateEngine(
        source, app.packageName, { PackageInstallerUpdater.installedFacts(app) }, prefs, HttpUrlUpdateHttp(rewrite = ::rewrite),
        FileResponseCache(File(layout.state, "update-cache").also { it.mkdirs() }), if (testBase == null) DownloaderApkFetcher() else ApkFetcher { u, d, h, z, p, c -> Downloader(allowInsecureForTests = true).download(rewrite(u), d, h, z, p, c) },
        { PackageInstallerUpdater.inspectApk(app, it) }, installer, File(layout.downloads, "update"),
        { StatFs(it.also { d -> d.mkdirs() }.path).availableBytes }, ::busy, ::network, System::currentTimeMillis,
        onState = { state = it },
    ).also { it.cleanup() }

    private fun network(): NetworkInfo {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        return NetworkInfo(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true, !(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ?: false))
    }

    private fun worker(name: String, f: () -> Unit) {
        if (!working.compareAndSet(false, true)) return
        Thread({ try { f() } finally { lastCheckedMs = prefs.lastCheckMs; working.set(false) } }, "androkern-update-$name").start()
    }

    /** Scheduled check (interval, off mode, rate limit and backoff are enforced by the engine) plus an automatic download if the user chose that. */
    fun checkIfDue() = worker("check") {
        if (state is UpdateState.Downloading || state is UpdateState.Installing) return@worker
        val s = engine.check(manual = false)
        if (s is UpdateState.Available && prefs.mode == UpdateMode.AUTO_DOWNLOAD) engine.download(s.manifest, userInitiated = false)
    }

    fun checkNow() = worker("check") { engine.check(manual = true) }
    fun download(m: ReleaseManifest) = worker("download") { engine.download(m, userInitiated = true) }
    fun cancel() = engine.cancelDownload()
    fun dismiss() = engine.dismiss()
    fun canDownload() = !busy()

    /** Starts the install if the grant exists; returns false when the user first has to allow installs in Android settings. */
    fun install(): Boolean {
        val r = engine.install()
        return r != UpdateEngine.InstallStart.NEEDS_PERMISSION
    }

    fun onInstallResult(success: Boolean, message: String) = engine.onInstallResult(success, message)

    fun chooseMode(v: UpdateMode) { prefs.mode = v; mode = v }
    fun chooseChannel(v: Channel) { prefs.channel = v; channel = v; if (state is UpdateState.Available || state is UpdateState.UpToDate) engine.dismiss() }
    fun chooseAllowMetered(v: Boolean) { prefs.allowMetered = v; allowMetered = v }
    fun unknownAppsIntent() = PackageInstallerUpdater.unknownAppsSettingsIntent(app)

    companion object {
        @Volatile var current: UpdateController? = null
        @Synchronized fun get(context: Context, layout: Layout): UpdateController = current ?: UpdateController(context, layout).also { current = it }
    }
}
