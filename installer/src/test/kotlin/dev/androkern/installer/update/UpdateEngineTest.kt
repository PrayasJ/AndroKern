package dev.androkern.installer.update

import dev.androkern.installer.net.Downloader
import dev.androkern.installer.tempRoot
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A fake HttpURLConnection serving [body] with Range support; [dropAfter] cuts the first response short. */
private class FakeConn(url: URL, val body: ByteArray, val log: MutableList<String?>, val dropAfter: Int, val first: Boolean) : HttpURLConnection(url) {
    private var range: String? = null
    private var start = 0
    override fun setRequestProperty(k: String, v: String) { if (k == "Range") range = v }
    override fun connect() {}
    override fun disconnect() {}
    override fun usingProxy() = false
    override fun getResponseCode(): Int { log += range; start = range?.let { Regex("""bytes=(\d+)-""").find(it)!!.groupValues[1].toInt() } ?: 0; return if (start > 0) 206 else 200 }
    override fun getHeaderField(name: String): String? = if (name == "Content-Range") "bytes $start-${body.size - 1}/${body.size}" else null
    override fun getContentLengthLong() = (body.size - start).toLong()
    override fun getInputStream(): InputStream {
        val data = body.copyOfRange(start, body.size)
        if (!(first && dropAfter >= 0)) return ByteArrayInputStream(data)
        return object : InputStream() {
            val inner = ByteArrayInputStream(data, 0, dropAfter)
            override fun read(): Int = inner.read()
            override fun read(b: ByteArray, o: Int, l: Int): Int = inner.read(b, o, l)
        } // ends early: the downloader sees a short body and resumes
    }
}

private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

private class Fx(
    val apk: ByteArray = ByteArray(300_000) { (it * 7).toByte() },
    val installedCode: Long = 4,
    val manifestCode: Long = 5,
    minFrom: Long = 1,
    val apkSignerOnDisk: Set<String> = setOf(CERT),
    val manifestSha: String? = null,
    manifestBody: String? = null,
    val channelInManifest: String = "stable",
    var busy: Boolean = false,
    var net: NetworkInfo = NetworkInfo(true, false),
    var free: Long = Long.MAX_VALUE,
    val dropAfter: Int = -1,
    val apkVersionOnDisk: Long = manifestCode,
    val mode: UpdateMode = UpdateMode.NOTIFY,
) {
    val src = UpdateSource("o", "r")
    val dir = tempRoot()
    val prefs = UpdatePrefs(File(dir, "update.properties")).also { it.mode = mode }
    var now = 10_000_000_000L
    val http = FakeHttp()
    val ranges = mutableListOf<String?>()
    var installed: File? = null
    var canInstall = true
    private var conns = 0
    val states = mutableListOf<UpdateState>()
    val manifestUrl = "https://github.com/o/r/releases/download/v1/androkern-update.json"
    val apkUrl = "https://github.com/o/r/releases/download/v1/androkern-1.2.0.apk"
    val mbody = manifestBody ?: manifestJson(code = manifestCode, minFrom = minFrom, size = apk.size.toLong(), sha = manifestSha ?: sha(apk), channel = channelInManifest)

    init {
        http.on(src.latestUrl(), 200, """{"tag_name":"v1","prerelease":false,"draft":false,"assets":[
          {"name":"androkern-update.json","size":300,"browser_download_url":"$manifestUrl"},
          {"name":"androkern-1.2.0.apk","size":${apk.size},"browser_download_url":"$apkUrl"}]}""")
        http.on(manifestUrl, 200, mbody)
    }

    val engine = UpdateEngine(
        src, "dev.androkern", { ApkFacts("dev.androkern", installedCode, setOf(CERT)) }, prefs, http, MemoryResponseCache(),
        DownloaderApkFetcher(Downloader(open = { u -> FakeConn(u, apk, ranges, dropAfter, conns++ == 0) }, sleep = {}, maxAttempts = 1)),
        { f -> if (f.length() == apk.size.toLong()) ApkFacts("dev.androkern", apkVersionOnDisk, apkSignerOnDisk) else null },
        object : UpdateInstaller { override fun canInstall() = canInstall; override fun install(apk: File, manifest: ReleaseManifest) { installed = apk } },
        File(dir, "downloads/update"), { free }, { busy }, { net }, { now }, onState = { states += it },
    )
}

class UpdateEngineTest {
    @Test fun happyPathCheckDownloadVerifyInstall() {
        val f = Fx()
        assertIs<UpdateState.Available>(f.engine.check(manual = true))
        val m = (f.engine.state as UpdateState.Available).manifest
        assertIs<UpdateState.Ready>(f.engine.download(m, userInitiated = true))
        assertTrue(f.states.any { it is UpdateState.Downloading } && f.states.any { it is UpdateState.Verifying })
        assertEquals(UpdateEngine.InstallStart.STARTED, f.engine.install())
        assertEquals(f.engine.apkFile(m), f.installed)
        assertIs<UpdateState.Installing>(f.engine.state)
        f.engine.onInstallResult(false, "STATUS_FAILURE")
        assertIs<UpdateState.Failed>(f.engine.state)
        assertEquals(0, f.prefs.failures); assertEquals(f.now, f.prefs.lastCheckMs)
    }

    @Test fun badHashIsRejectedAndDeleted() {
        val f = Fx(manifestSha = "00".repeat(32))
        f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        val s = f.engine.download(m, true)
        assertEquals(FailReason.BAD_HASH, (s as UpdateState.Failed).reason)
        assertFalse(f.engine.apkFile(m).exists()); assertFalse(File(f.engine.apkFile(m).path + ".part").exists())
        assertEquals(null, s.manifest, "a bad file is not retried blindly")
    }

    @Test fun wrongCertificateIsRejectedAndDeleted() {
        val f = Fx(apkSignerOnDisk = setOf("11".repeat(32)))
        f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        assertEquals(FailReason.WRONG_CERT, (f.engine.download(m, true) as UpdateState.Failed).reason)
        assertFalse(f.engine.apkFile(m).exists()); assertEquals(null, f.installed)
    }

    @Test fun apkWithAnotherVersionThanTheManifestIsRejected() {
        val f = Fx(apkVersionOnDisk = 9)
        f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        assertEquals(FailReason.BAD_APK, (f.engine.download(m, true) as UpdateState.Failed).reason)
    }

    @Test fun downgradeIsNeverOffered() {
        for (installed in listOf(5L, 9L)) {
            val f = Fx(installedCode = installed)
            assertEquals(UpdateState.UpToDate, f.engine.check(true))
        }
    }

    @Test fun apkThatIsNotNewerThanInstalledIsRefusedAtVerification() {
        // installed app got updated by other means between check and verify
        val f = Fx(); f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        val g = Fx(installedCode = 5, apkVersionOnDisk = 5)
        val r = ApkVerifier.verify(ApkFacts("dev.androkern", 5, setOf(CERT)), ApkFacts("dev.androkern", 5, setOf(CERT)), m)
        assertEquals(ApkVerifier.Reason.DOWNGRADE, (r as ApkVerifier.Result.Rejected).reason)
        assertEquals(UpdateState.UpToDate, g.engine.check(true))
    }

    @Test fun minFromRequiresAnIntermediateRelease() {
        val f = Fx(installedCode = 2, minFrom = 4)
        val s = f.engine.check(true)
        assertEquals(FailReason.NEEDS_INTERMEDIATE, (s as UpdateState.Failed).reason)
    }

    @Test fun interruptedDownloadResumesWithoutRefetchingBytes() {
        val f = Fx(dropAfter = 100_000)
        f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        val s1 = f.engine.download(m, true)
        assertEquals(FailReason.DOWNLOAD_INTERRUPTED, (s1 as UpdateState.Failed).reason)
        assertEquals(m, s1.manifest, "retry is possible")
        assertEquals(100_000, File(f.engine.apkFile(m).path + ".part").length())
        assertIs<UpdateState.Ready>(f.engine.download(m, true))
        assertEquals(listOf(null, "bytes=100000-"), f.ranges)
    }

    @Test fun corruptManifestIsIgnored() {
        for (body in listOf("garbage", "{}", manifestJson(sha = "zz"))) {
            val f = Fx(manifestBody = body)
            val s = f.engine.check(true)
            assertEquals(FailReason.CORRUPT_MANIFEST, (s as UpdateState.Failed).reason, body)
            assertEquals(1, f.prefs.failures)
        }
    }

    @Test fun manifestThatDisagreesWithTheReleaseIsCorrupt() {
        assertEquals(FailReason.CORRUPT_MANIFEST, ((Fx(manifestBody = manifestJson(size = 12345)).engine.check(true)) as UpdateState.Failed).reason)
        assertEquals(FailReason.CORRUPT_MANIFEST, ((Fx(channelInManifest = "beta").engine.check(true)) as UpdateState.Failed).reason)
    }

    @Test fun rateLimitBlocksFurtherChecksUntilReset() {
        val f = Fx()
        f.http.replies.remove(f.src.latestUrl())
        val reset = (f.now + 1_800_000) / 1000
        f.http.on(f.src.latestUrl(), 403, "{}", mapOf("x-ratelimit-remaining" to "0", "x-ratelimit-reset" to "$reset"))
        assertEquals(FailReason.RATE_LIMITED, (f.engine.check(true) as UpdateState.Failed).reason)
        assertEquals(reset * 1000, f.prefs.blockedUntilMs)
        val before = f.http.requests.size
        f.engine.dismiss()
        assertEquals(FailReason.RATE_LIMITED, (f.engine.check(true) as UpdateState.Failed).reason)
        assertEquals(before, f.http.requests.size, "no request while blocked")
        f.now = reset * 1000 + 1
        f.http.replies.remove(f.src.latestUrl()); Fx().let { g -> f.http.on(f.src.latestUrl(), 200, """{"tag_name":"v1","assets":[]}""") }
        f.engine.dismiss(); f.engine.check(true)
        assertTrue(f.http.requests.size > before, "asks again once the reset time has passed")
    }

    @Test fun offlineDoesNotCallTheNetworkAndNetworkErrorsCountAsFailures() {
        val f = Fx(net = NetworkInfo(false, false))
        assertEquals(FailReason.OFFLINE, (f.engine.check(true) as UpdateState.Failed).reason)
        assertTrue(f.http.requests.isEmpty())
        val g = Fx(); g.http.replies.clear()
        assertEquals(FailReason.OFFLINE, (g.engine.check(true) as UpdateState.Failed).reason)
        assertEquals(1, g.prefs.failures)
    }

    @Test fun lowStorageStopsBeforeDownloading() {
        val f = Fx(free = 1_000_000)
        f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        assertEquals(FailReason.LOW_STORAGE, (f.engine.download(m, true) as UpdateState.Failed).reason)
        assertTrue(f.ranges.isEmpty())
    }

    @Test fun noDownloadOrInstallWhileAnInstallMigrationOrBackupRuns() {
        val f = Fx()
        f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest
        f.busy = true
        assertEquals(UpdateState.Available(m), f.engine.download(m, true)); assertTrue(f.ranges.isEmpty())
        f.busy = false; f.engine.download(m, true); f.busy = true
        assertEquals(UpdateEngine.InstallStart.BUSY, f.engine.install()); assertEquals(null, f.installed)
        assertIs<UpdateState.Ready>(f.engine.state)
    }

    @Test fun missingUnknownAppsGrantKeepsTheApkReady() {
        val f = Fx(); f.engine.check(true); f.engine.download((f.engine.state as UpdateState.Available).manifest, true)
        f.canInstall = false
        assertEquals(UpdateEngine.InstallStart.NEEDS_PERMISSION, f.engine.install()); assertIs<UpdateState.Ready>(f.engine.state)
    }

    @Test fun fileTamperedAfterVerificationIsCaughtBeforeInstall() {
        val f = Fx(); f.engine.check(true); val m = (f.engine.state as UpdateState.Available).manifest; f.engine.download(m, true)
        f.engine.apkFile(m).also { val b = it.readBytes(); b[10] = (b[10] + 1).toByte(); it.writeBytes(b) }
        assertEquals(UpdateEngine.InstallStart.FILE_CHANGED, f.engine.install()); assertEquals(null, f.installed); assertFalse(f.engine.apkFile(m).exists())
    }

    @Test fun automaticDownloadIsSkippedOnMeteredNetwork() {
        val f = Fx(net = NetworkInfo(true, true), mode = UpdateMode.AUTO_DOWNLOAD)
        f.engine.check(false); val m = (f.engine.state as UpdateState.Available).manifest
        assertEquals(UpdateState.Available(m), f.engine.download(m, userInitiated = false)); assertTrue(f.ranges.isEmpty())
        assertIs<UpdateState.Ready>(f.engine.download(m, userInitiated = true))
    }

    @Test fun scheduledCheckHonorsTheIntervalAndOffMode() {
        val f = Fx(); f.engine.check(false); assertTrue(f.http.requests.isNotEmpty())
        val n = f.http.requests.size; f.engine.dismiss(); f.engine.check(false)
        assertEquals(n, f.http.requests.size, "second automatic check inside the interval is skipped")
        val g = Fx(mode = UpdateMode.OFF); g.engine.check(false); assertTrue(g.http.requests.isEmpty())
    }

    @Test fun noSourceConfigured() {
        val f = Fx(); val e = UpdateEngine(null, "dev.androkern", { ApkFacts("dev.androkern", 1, setOf(CERT)) }, f.prefs, f.http, MemoryResponseCache(), DownloaderApkFetcher(), { null },
            object : UpdateInstaller { override fun canInstall() = true; override fun install(apk: File, manifest: ReleaseManifest) {} }, f.dir, { 0 }, { false }, { NetworkInfo(true, false) }, { 1 })
        assertEquals(FailReason.NOT_CONFIGURED, (e.check(true) as UpdateState.Failed).reason)
    }

    @Test fun cleanupRemovesOldApks() {
        val f = Fx(); f.engine.dir().mkdirs()
        listOf("androkern-3.apk", "androkern-4.apk.part", "androkern-5.apk", "other.txt").forEach { File(f.engine.dir(), it).writeText("x") }
        f.engine.cleanup()
        assertEquals(setOf("androkern-5.apk", "other.txt"), f.engine.dir().list()!!.toSet())
    }
}
