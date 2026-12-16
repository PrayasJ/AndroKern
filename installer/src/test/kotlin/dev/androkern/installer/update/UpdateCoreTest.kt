package dev.androkern.installer.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val CERT = "ab".repeat(32)
val SHA = "cd".repeat(32)

fun manifestJson(
    code: Long = 5, minFrom: Long = 1, channel: String = "stable", apk: String = "androkern-1.2.0.apk", size: Long = 1000,
    cert: String = CERT, sha: String = SHA, appId: String = "dev.androkern", extra: String = "",
) = """{"schema":1,"applicationId":"$appId","versionName":"1.2.0","versionCode":$code,"minFromVersionCode":$minFrom,"channel":"$channel",
 "changelog":"Fixes é\n- a","apk":{"name":"$apk","sha256":"$sha","size":$size},"certSha256":"$cert"$extra}"""

class JsonTest {
    @Test fun parsesAndRejects() {
        assertEquals(mapOf("a" to listOf(1L, 2.5, true, null, "x\"y")), Json.parse("""{"a":[1,2.5,true,null,"x\"y"]}"""))
        for (bad in listOf("", "{", "[1,]", """{"a":}""", "{} x", "\"\u0001\"", "nul", """{"a" 1}""", "[" .repeat(100) + "]".repeat(100)))
            assertFailsWith<JsonException>(bad) { Json.parse(bad) }
    }
}

class ManifestTest {
    @Test fun parsesAColonFingerprintAndNormalizes() {
        val m = ReleaseManifest.parse(manifestJson(cert = CERT.chunked(2).joinToString(":").uppercase()))
        assertEquals(CERT, m.certSha256); assertEquals(5, m.versionCode); assertEquals(Channel.STABLE, m.channel)
        assertEquals("Fixes é\n- a", m.changelog)
    }

    @Test fun rejectsCorruptManifests() {
        val bad = listOf(
            "not json", "[]", manifestJson().replace("\"schema\":1", "\"schema\":2"), manifestJson(sha = "zz"), manifestJson(cert = "abcd"),
            manifestJson(code = 0), manifestJson(code = 5, minFrom = 9), manifestJson(apk = "../evil.apk"), manifestJson(apk = "a.zip"),
            manifestJson(size = 0), manifestJson(channel = "nightly"), manifestJson(appId = "x"), manifestJson().replace("\"versionName\":\"1.2.0\",", ""),
            manifestJson().replace("\"versionCode\":5", "\"versionCode\":\"5\""),
        )
        for (b in bad) assertFailsWith<JsonException>(b) { ReleaseManifest.parse(b) }
    }
}

class GitHubReleasesTest {
    private fun rel(tag: String, pre: Boolean = false, draft: Boolean = false, url: String = "https://github.com/o/r/releases/download/$tag/androkern-update.json") =
        """{"tag_name":"$tag","prerelease":$pre,"draft":$draft,"assets":[{"name":"androkern-update.json","size":300,"browser_download_url":"$url"},
        {"name":"androkern-1.2.0.apk","size":1000,"browser_download_url":"https://github.com/o/r/releases/download/$tag/androkern-1.2.0.apk"}]}"""

    @Test fun latestIsOneObject() {
        val c = GitHubReleases.candidates(rel("v1.2.0"), Channel.STABLE)
        assertEquals(listOf("v1.2.0"), c.map { it.tag })
        assertNotNull(GitHubReleases.pickAssets(c)!!.asset("androkern-1.2.0.apk"))
    }

    @Test fun stableSkipsPrereleasesAndDraftsBetaTakesThem() {
        val list = "[" + listOf(rel("v2.0.0-beta1", pre = true), rel("v1.9.9", draft = true), rel("v1.2.0")).joinToString(",") + "]"
        assertEquals(listOf("v1.2.0"), GitHubReleases.candidates(list, Channel.STABLE).map { it.tag })
        assertEquals(listOf("v2.0.0-beta1", "v1.2.0"), GitHubReleases.candidates(list, Channel.BETA).map { it.tag })
    }

    @Test fun untrustedAssetUrlsAreDropped() {
        for (u in listOf("http://github.com/x", "https://evil.example/x", "https://github.com.evil.example/x", "ftp://github.com/x", "not a url"))
            assertNull(GitHubReleases.parseLatest(rel("v1", url = u)).asset("androkern-update.json"), u)
        assertNotNull(GitHubReleases.parseLatest(rel("v1", url = "https://objects.githubusercontent.com/x")).asset("androkern-update.json"))
    }

    @Test fun corruptListingFails() {
        assertFailsWith<JsonException> { GitHubReleases.candidates("{\"tag_name\":5}", Channel.STABLE) }
        assertFailsWith<JsonException> { GitHubReleases.candidates("<html>", Channel.BETA) }
    }

    @Test fun sourceIsValidated() {
        assertNull(UpdateSource.parse("a/b/c")); assertNull(UpdateSource.parse("a/../b")); assertNull(UpdateSource.parse("a b/c")); assertNull(UpdateSource.parse(""))
        assertEquals("https://api.github.com/repos/o/r/releases/latest", UpdateSource.parse("o/r")!!.latestUrl())
    }
}

class FakeHttp : UpdateHttp {
    val replies = HashMap<String, ArrayDeque<() -> HttpReply>>()
    val requests = mutableListOf<Pair<String, String?>>()
    fun on(url: String, vararg r: () -> HttpReply) { replies.getOrPut(url) { ArrayDeque() }.addAll(r) }
    fun on(url: String, code: Int, body: String = "", headers: Map<String, String> = emptyMap()) = on(url, { HttpReply(code, headers, body.toByteArray()) })
    override fun get(url: String, etag: String?, maxBytes: Long): HttpReply {
        requests += url to etag
        val q = replies[url] ?: throw java.io.IOException("no route (offline) $url")
        return (if (q.size > 1) q.removeFirst() else q.first())()
    }
}

class ReleaseFetcherTest {
    private val url = "https://api.github.com/repos/o/r/releases/latest"
    private var t = 1_000_000L

    @Test fun etagIsSentAndA304ServesTheCachedBody() {
        val http = FakeHttp(); val cache = MemoryResponseCache()
        http.on(url, { HttpReply(200, mapOf("ETag" to "\"abc\""), "BODY".toByteArray()) }, { HttpReply(304, emptyMap(), ByteArray(0)) })
        val f = ReleaseFetcher(http, cache) { t }
        assertEquals(FetchResult.Ok("BODY", false), f.fetch(url))
        assertEquals(FetchResult.Ok("BODY", true), f.fetch(url))
        assertEquals(listOf(url to null, url to "\"abc\""), http.requests)
    }

    @Test fun rateLimitUsesResetThenRetryAfterAndIsBounded() {
        val http = FakeHttp(); val f = ReleaseFetcher(http, MemoryResponseCache()) { t }
        http.on(url, 403, "{}", mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "${(t + 600_000) / 1000}"))
        assertEquals(FetchResult.RateLimited(t + 600_000), f.fetch(url))
        val h2 = FakeHttp(); h2.on(url, 429, "", mapOf("Retry-After" to "120"))
        assertEquals(FetchResult.RateLimited(t + 120_000), ReleaseFetcher(h2, MemoryResponseCache()) { t }.fetch(url))
        val h3 = FakeHttp(); h3.on(url, 403, "You have exceeded a secondary rate limit")
        assertEquals(FetchResult.RateLimited(t + 60_000), ReleaseFetcher(h3, MemoryResponseCache()) { t }.fetch(url))
        val h4 = FakeHttp(); h4.on(url, 429, "", mapOf("Retry-After" to "99999999"))
        assertEquals(FetchResult.RateLimited(t + RateLimit.MAX_WAIT_MS), ReleaseFetcher(h4, MemoryResponseCache()) { t }.fetch(url))
    }

    @Test fun otherStatuses() {
        val http = FakeHttp(); val f = ReleaseFetcher(http, MemoryResponseCache()) { t }
        http.on(url, 404); assertEquals(FetchResult.NotFound, f.fetch(url))
        val h2 = FakeHttp(); h2.on(url, 500); assertIs<FetchResult.Failed>(ReleaseFetcher(h2, MemoryResponseCache()) { t }.fetch(url))
        val h3 = FakeHttp(); h3.on(url, 403, "forbidden"); assertIs<FetchResult.Failed>(ReleaseFetcher(h3, MemoryResponseCache()) { t }.fetch(url))
        assertEquals(FetchResult.Offline, ReleaseFetcher(FakeHttp(), MemoryResponseCache()) { t }.fetch(url))
    }
}

class PolicyTest {
    private fun m(code: Long, min: Long = 1, id: String = "dev.androkern") = ReleaseManifest.parse(manifestJson(code = code, minFrom = min, appId = id))

    @Test fun versionRules() {
        assertIs<VersionPolicy.Decision.Available>(VersionPolicy.decide(4, "dev.androkern", m(5)))
        assertEquals(VersionPolicy.Decision.UpToDate, VersionPolicy.decide(5, "dev.androkern", m(5)))
        assertIs<VersionPolicy.Decision.Downgrade>(VersionPolicy.decide(6, "dev.androkern", m(5)))
        assertEquals(VersionPolicy.Decision.NeedsIntermediate(2, 3), VersionPolicy.decide(2, "dev.androkern", m(5, min = 3)))
        assertIs<VersionPolicy.Decision.Available>(VersionPolicy.decide(3, "dev.androkern", m(5, min = 3)))
        assertIs<VersionPolicy.Decision.WrongApp>(VersionPolicy.decide(4, "dev.androkern", m(5, id = "dev.other")))
    }

    private val on = NetworkInfo(true, false)
    private val p = CheckPolicy()
    private val H = 3_600_000L

    @Test fun schedulerIntervalAndModes() {
        val now = 100 * H
        assertTrue(p.mayCheck(UpdateMode.NOTIFY, false, now, 0, 0, 0, on).allowed)
        assertEquals(CheckPolicy.Why.TOO_SOON, p.mayCheck(UpdateMode.NOTIFY, false, now, now - 2 * H, 0, 0, on).why)
        assertTrue(p.mayCheck(UpdateMode.NOTIFY, false, now, now - 6 * H, 0, 0, on).allowed)
        assertEquals(CheckPolicy.Why.DISABLED, p.mayCheck(UpdateMode.OFF, false, now, 0, 0, 0, on).why)
        assertTrue(p.mayCheck(UpdateMode.OFF, true, now, 0, 0, 0, on).allowed, "manual works even when automatic checks are off")
        assertTrue(p.mayCheck(UpdateMode.NOTIFY, true, now, now - 1, 0, 0, on).allowed, "manual skips the interval")
        assertTrue(p.mayCheck(UpdateMode.NOTIFY, false, now, now + 5 * H, 0, 0, on).allowed, "clock set back must not wedge the schedule")
    }

    @Test fun rateLimitBlockOfflineAndBackoff() {
        val now = 100 * H
        assertEquals(CheckPolicy.Why.RATE_LIMITED, p.mayCheck(UpdateMode.AUTO_DOWNLOAD, true, now, 0, now + 1, 0, on).why)
        assertEquals(CheckPolicy.Why.OFFLINE, p.mayCheck(UpdateMode.NOTIFY, true, now, 0, 0, 0, NetworkInfo(false, false)).why)
        assertEquals(0, p.backoffMs(0)); assertEquals(5 * 60_000L, p.backoffMs(1)); assertEquals(10 * 60_000L, p.backoffMs(2)); assertEquals(6 * H, p.backoffMs(40))
        // interval has passed but the last attempt failed 1 minute ago: back off
        assertEquals(CheckPolicy.Why.BACKOFF, CheckPolicy(intervalMs = 1000).mayCheck(UpdateMode.NOTIFY, false, now, now - 60_000, 0, 1, on).why)
    }

    @Test fun downloadRules() {
        val metered = NetworkInfo(true, true)
        assertTrue(p.mayDownload(UpdateMode.AUTO_DOWNLOAD, false, false, on))
        assertFalse(p.mayDownload(UpdateMode.NOTIFY, false, false, on))
        assertFalse(p.mayDownload(UpdateMode.AUTO_DOWNLOAD, false, false, metered))
        assertTrue(p.mayDownload(UpdateMode.AUTO_DOWNLOAD, false, true, metered))
        assertTrue(p.mayDownload(UpdateMode.NOTIFY, true, false, metered), "an explicit tap is allowed on metered")
        assertFalse(p.mayDownload(UpdateMode.AUTO_DOWNLOAD, true, true, NetworkInfo(false, false)))
    }
}

class ApkVerifierTest {
    private val m = ReleaseManifest.parse(manifestJson(code = 5))
    private val inst = ApkFacts("dev.androkern", 4, setOf(CERT))
    private fun rej(a: ApkFacts, i: ApkFacts = inst) = (ApkVerifier.verify(a, i, m) as ApkVerifier.Result.Rejected).reason

    @Test fun acceptsSameSigner() = assertEquals(ApkVerifier.Result.Ok, ApkVerifier.verify(ApkFacts("dev.androkern", 5, setOf(CERT.uppercase())), inst, m))

    @Test fun rejections() {
        assertEquals(ApkVerifier.Reason.WRONG_CERT, rej(ApkFacts("dev.androkern", 5, setOf("11".repeat(32)))))
        assertEquals(ApkVerifier.Reason.WRONG_CERT, rej(ApkFacts("dev.androkern", 5, setOf(CERT, "11".repeat(32)))), "extra signer is a different set")
        assertEquals(ApkVerifier.Reason.NO_SIGNATURE, rej(ApkFacts("dev.androkern", 5, emptySet())))
        assertEquals(ApkVerifier.Reason.WRONG_PACKAGE, rej(ApkFacts("dev.evil", 5, setOf(CERT))))
        assertEquals(ApkVerifier.Reason.WRONG_VERSION, rej(ApkFacts("dev.androkern", 6, setOf(CERT))))
        assertEquals(ApkVerifier.Reason.DOWNGRADE, rej(ApkFacts("dev.androkern", 5, setOf(CERT)), inst.copy(versionCode = 9)))
        // installed app signed by another key than the manifest pins: manifest must not win
        val other = "22".repeat(32)
        assertEquals(ApkVerifier.Reason.MANIFEST_CERT_MISMATCH, rej(ApkFacts("dev.androkern", 5, setOf(other)), inst.copy(signerSha256 = setOf(other))))
    }
}

class StateMachineTest {
    private val m = ReleaseManifest.parse(manifestJson())
    private fun run(busy: Boolean, vararg e: UpdateEvent): UpdateState = e.fold(UpdateState.Idle as UpdateState) { s, ev -> UpdateMachine.reduce(s, ev, busy) }

    @Test fun happyPath() {
        val s = run(false, UpdateEvent.CheckStarted, UpdateEvent.CheckFound(m), UpdateEvent.DownloadStarted(m), UpdateEvent.Progress(5, 10),
            UpdateEvent.DownloadFinished, UpdateEvent.Verified, UpdateEvent.InstallStarted)
        assertEquals(UpdateState.Installing(m), s)
    }

    @Test fun neverStartsDownloadOrInstallWhileBusy() {
        val avail = run(false, UpdateEvent.CheckStarted, UpdateEvent.CheckFound(m))
        assertEquals(avail, UpdateMachine.reduce(avail, UpdateEvent.DownloadStarted(m), busy = true))
        val ready = UpdateState.Ready(m)
        assertEquals(ready, UpdateMachine.reduce(ready, UpdateEvent.InstallStarted, busy = true))
        assertFalse(UpdateMachine.canDownload(avail, busy = true)); assertTrue(UpdateMachine.canDownload(avail, busy = false))
    }

    @Test fun illegalTransitionsAreIgnored() {
        assertEquals(UpdateState.Idle, run(false, UpdateEvent.Verified, UpdateEvent.InstallStarted, UpdateEvent.DownloadStarted(m), UpdateEvent.DownloadFinished))
        val dl = UpdateState.Downloading(m, 1, 2)
        assertEquals(dl, UpdateMachine.reduce(dl, UpdateEvent.CheckStarted, false), "no check during a download")
    }

    @Test fun failureKeepsCandidateOnlyWhenRetryable() {
        val dl = UpdateState.Downloading(m, 1, 2)
        assertEquals(UpdateState.Failed(FailReason.DOWNLOAD_INTERRUPTED, "", m), UpdateMachine.reduce(dl, UpdateEvent.Failure(FailReason.DOWNLOAD_INTERRUPTED), false))
        assertEquals(UpdateState.Failed(FailReason.BAD_HASH, "", null), UpdateMachine.reduce(dl, UpdateEvent.Failure(FailReason.BAD_HASH), false))
        assertEquals(UpdateState.Available(m), UpdateMachine.reduce(UpdateState.Failed(FailReason.LOW_STORAGE, "", m), UpdateEvent.Dismiss, false))
    }
}
