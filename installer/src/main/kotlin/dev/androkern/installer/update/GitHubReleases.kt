package dev.androkern.installer.update

import java.io.IOException
import java.net.URI

/** `owner/repo` of the release source. Validated so it can never smuggle extra path or query parts into the API URL. */
data class UpdateSource(val owner: String, val repo: String) {
    init {
        require(Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})").matches(owner)) { "bad owner" }
        require(Regex("[A-Za-z0-9._-]{1,100}").matches(repo) && repo != "." && repo != "..") { "bad repo" }
    }
    val display get() = "github.com/$owner/$repo"
    fun latestUrl() = "https://api.github.com/repos/$owner/$repo/releases/latest"
    fun listUrl() = "https://api.github.com/repos/$owner/$repo/releases?per_page=10"
    fun urlFor(channel: Channel) = if (channel == Channel.STABLE) latestUrl() else listUrl()

    companion object {
        fun parse(s: String): UpdateSource? {
            val p = s.trim().split('/')
            return if (p.size == 2) runCatching { UpdateSource(p[0], p[1]) }.getOrNull() else null
        }
    }
}

data class ReleaseAsset(val name: String, val size: Long, val url: String)

data class ReleaseInfo(val tag: String, val prerelease: Boolean, val draft: Boolean, val assets: List<ReleaseAsset>) {
    fun asset(name: String): ReleaseAsset? = assets.firstOrNull { it.name == name }
}

/** Parsing of the GitHub Releases API (`/releases/latest` is one object, `/releases` is an array). */
object GitHubReleases {
    /** Downloads may only come from GitHub itself (release assets redirect to its CDN host, which HttpURLConnection follows). */
    fun isTrustedAssetUrl(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = try { URI(url).host?.lowercase() } catch (_: Exception) { null } ?: return false
        return host == "github.com" || host.endsWith(".github.com") || host.endsWith(".githubusercontent.com")
    }

    fun parseRelease(o: Map<String, Any?>): ReleaseInfo {
        val assets = (o["assets"] as? List<*> ?: emptyList<Any?>()).mapNotNull { a ->
            val m = a as? Map<*, *> ?: return@mapNotNull null
            val name = m["name"] as? String ?: return@mapNotNull null
            val url = m["browser_download_url"] as? String ?: return@mapNotNull null
            val size = m["size"] as? Long ?: return@mapNotNull null
            if (!isTrustedAssetUrl(url)) return@mapNotNull null // an untrusted URL is the same as no asset
            ReleaseAsset(name, size, url)
        }
        return ReleaseInfo(o.str("tag_name"), o.bool("prerelease"), o.bool("draft"), assets)
    }

    fun parseLatest(body: String): ReleaseInfo = parseRelease(Json.parse(body).asObj("release"))

    fun parseList(body: String): List<ReleaseInfo> =
        Json.parse(body).asList("releases").map { parseRelease(it.asObj("release")) }

    /** The release a channel considers: stable skips drafts and pre-releases, beta takes the newest non-draft. */
    fun candidates(body: String, channel: Channel): List<ReleaseInfo> {
        val all = if (channel == Channel.STABLE && body.trimStart().startsWith("{")) listOf(parseLatest(body)) else parseList(body)
        return all.filter { !it.draft && (channel == Channel.BETA || !it.prerelease) }
    }

    /** First candidate that carries the manifest and a matching APK asset; the manifest names the APK, the asset list proves it exists. */
    fun pickAssets(candidates: List<ReleaseInfo>): ReleaseInfo? = candidates.firstOrNull { it.asset(ReleaseManifest.FILE_NAME) != null }
}

// ---- HTTP boundary (faked in tests; the only network the updater does is these GETs) ----

class HttpReply(val code: Int, headers: Map<String, String>, val body: ByteArray) {
    val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }
    fun header(name: String): String? = headers[name.lowercase()]
}

interface UpdateHttp {
    /** One GET. Network failure (offline, DNS, timeout) must surface as an [IOException]. */
    fun get(url: String, etag: String?, maxBytes: Long): HttpReply
}

/** Real implementation over HttpURLConnection. Not unit tested (no network in tests); exercised on devices. */
class HttpUrlUpdateHttp(private val userAgent: String = "AndroKern-updater", private val rewrite: (String) -> String = { it }) : UpdateHttp {
    override fun get(url: String, etag: String?, maxBytes: Long): HttpReply {
        if (!url.startsWith("https://")) throw IOException("refusing non-https URL")
        val c = java.net.URL(rewrite(url)).openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "application/vnd.github+json, application/json, */*")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (etag != null) c.setRequestProperty("If-None-Match", etag)
            val code = c.responseCode
            val headers = HashMap<String, String>()
            for ((k, v) in c.headerFields) if (k != null && v.isNotEmpty()) headers[k] = v.last()
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val buf = java.io.ByteArrayOutputStream()
            stream?.use { s ->
                val b = ByteArray(16 * 1024)
                while (true) {
                    val n = s.read(b); if (n < 0) break
                    buf.write(b, 0, n)
                    if (buf.size() > maxBytes) throw IOException("response larger than $maxBytes bytes")
                }
            }
            return HttpReply(code, headers, buf.toByteArray())
        } finally { c.disconnect() }
    }
}

/** Last good response per URL, so a 304 can be answered without a body (conditional requests do not count against the rate limit). */
interface ResponseCache {
    fun get(key: String): CachedResponse?
    fun put(key: String, value: CachedResponse)
}
data class CachedResponse(val etag: String, val body: String)

class MemoryResponseCache : ResponseCache {
    private val m = HashMap<String, CachedResponse>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: CachedResponse) { m[key] = value }
}

sealed class FetchResult {
    data class Ok(val body: String, val notModified: Boolean) : FetchResult()
    /** GitHub's unauthenticated limit is 60 requests an hour; [retryAtMs] is when asking again is allowed. */
    data class RateLimited(val retryAtMs: Long) : FetchResult()
    object NotFound : FetchResult()
    object Offline : FetchResult()
    data class Failed(val message: String) : FetchResult()
}

object RateLimit {
    const val MIN_WAIT_MS = 60_000L
    const val MAX_WAIT_MS = 2 * 3_600_000L

    /** Wait until when after a 403/429, honoring Retry-After, then X-RateLimit-Reset, else a minute; always bounded. */
    fun retryAt(reply: HttpReply, nowMs: Long): Long {
        val retryAfter = reply.header("retry-after")?.trim()?.toLongOrNull()
        val reset = reply.header("x-ratelimit-reset")?.trim()?.toLongOrNull()
        val remaining = reply.header("x-ratelimit-remaining")?.trim()?.toLongOrNull()
        val at = when {
            retryAfter != null -> nowMs + retryAfter * 1000
            remaining == 0L && reset != null -> reset * 1000
            else -> nowMs + MIN_WAIT_MS
        }
        return at.coerceIn(nowMs + MIN_WAIT_MS, nowMs + MAX_WAIT_MS)
    }

    fun isLimited(reply: HttpReply): Boolean =
        reply.code == 429 || (reply.code == 403 && (reply.header("x-ratelimit-remaining")?.trim() == "0" || reply.header("retry-after") != null ||
            String(reply.body, Charsets.UTF_8).contains("rate limit", ignoreCase = true)))
}

/** One conditional GET against the API with ETag caching and rate-limit awareness. */
class ReleaseFetcher(private val http: UpdateHttp, private val cache: ResponseCache, private val now: () -> Long) {
    fun fetch(url: String, maxBytes: Long = 2_000_000): FetchResult {
        val cached = cache.get(url)
        val reply = try { http.get(url, cached?.etag, maxBytes) } catch (e: IOException) { return FetchResult.Offline }
        return when {
            reply.code == 200 -> {
                val body = String(reply.body, Charsets.UTF_8)
                reply.header("etag")?.let { cache.put(url, CachedResponse(it, body)) }
                FetchResult.Ok(body, notModified = false)
            }
            reply.code == 304 -> if (cached != null) FetchResult.Ok(cached.body, notModified = true) else FetchResult.Failed("HTTP 304 without a cached response")
            RateLimit.isLimited(reply) -> FetchResult.RateLimited(RateLimit.retryAt(reply, now()))
            reply.code == 404 -> FetchResult.NotFound
            else -> FetchResult.Failed("HTTP ${reply.code}")
        }
    }
}
