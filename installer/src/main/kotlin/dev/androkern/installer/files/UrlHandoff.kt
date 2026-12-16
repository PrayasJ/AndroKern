package dev.androkern.installer.files

import java.io.File
import java.net.URI

/**
 * The guest-to-Android URL hand-off (a setting, off by default). A guest shim writes one line to a unix socket in the
 * rootfs and the app opens the URL with an ACTION_VIEW intent. Everything arriving on the socket is untrusted (any guest
 * program can write to it), so the app accepts exactly one request shape and validates the URL here.
 *
 *   request  `OPEN <url>\n`      reply  `OK\n` or `ERR <reason>\n`
 */
object UrlHandoff {
    const val SOCKET_NAME = "androkern-open.sock"
    const val MAX_LINE = 2300
    const val MAX_URL = 2048
    /** Per-request minimum spacing, so a loop in the guest cannot flood the Android side with browser windows. */
    const val MIN_INTERVAL_MS = 2000L
    val ALLOWED_SCHEMES = setOf("http", "https")

    const val SHIM_PATH = "/opt/androkern/bin/androkern-open"
    const val XDG_OPEN_LINK = "usr/local/bin/xdg-open"

    sealed interface Parsed {
        data class Open(val url: String) : Parsed
        data class Rejected(val reason: String) : Parsed
    }

    /** Parses one request line (without the newline). */
    fun parseRequest(line: String): Parsed {
        if (line.length > MAX_LINE) return Parsed.Rejected("too long")
        if (!line.startsWith("OPEN ")) return Parsed.Rejected("unknown command")
        return when (val v = validateUrl(line.removePrefix("OPEN "))) {
            is Validation.Ok -> Parsed.Open(v.url)
            is Validation.Bad -> Parsed.Rejected(v.reason)
        }
    }

    sealed interface Validation {
        data class Ok(val url: String) : Validation
        data class Bad(val reason: String) : Validation
    }

    /**
     * Allows only absolute http(s) URLs with a host, no user info (the classic `https://bank.com@evil.com` trick), no
     * whitespace or control characters, no raw non-ASCII in the authority (homograph tricks: it must be punycode),
     * and a bounded length. The accepted URL is returned unchanged (never rewritten), so what the user sees in the browser is what the guest sent.
     */
    fun validateUrl(raw: String): Validation {
        val url = raw.trim()
        if (url.isEmpty()) return Validation.Bad("empty")
        if (url.length > MAX_URL) return Validation.Bad("too long")
        if (url.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) return Validation.Bad("illegal character")
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme !in ALLOWED_SCHEMES) return Validation.Bad("scheme not allowed")
        if (!url.substring(scheme.length).startsWith("://")) return Validation.Bad("not a web address")
        val uri = try { URI(url) } catch (_: Exception) { return Validation.Bad("malformed") }
        val authority = uri.rawAuthority ?: return Validation.Bad("no host")
        if ('@' in authority) return Validation.Bad("user info not allowed")
        if (authority.any { it.code > 0x7e }) return Validation.Bad("host must be ASCII (punycode)")
        val host = uri.host ?: return Validation.Bad("no host")
        if (host.isEmpty()) return Validation.Bad("no host")
        return Validation.Ok(url)
    }

    /** Host path of the socket (in the app's compositor/guest runtime dir, `rootfs/tmp/xdg`). */
    fun socketFile(socketDir: File) = File(socketDir, SOCKET_NAME)

    /**
     * Turns the hand-off on or off in the rootfs: one symlink `/usr/local/bin/xdg-open` to the shim (it comes before
     * `/usr/bin` in PATH). With it removed the guest behaves exactly as before. The shim itself falls back to the
     * real `xdg-open` for anything that is not an http(s) URL or when the app is not listening.
     */
    fun setEnabledInRootfs(rootfs: File, wanted: Boolean) {
        // Without the shim (add-on not installed or removed) a link would dangle and break xdg-open: stay off.
        val enabled = wanted && File(rootfs, SHIM_PATH.removePrefix("/")).isFile
        val link = File(rootfs, XDG_OPEN_LINK)
        val p = link.toPath()
        val exists = java.nio.file.Files.isSymbolicLink(p)
        if (enabled) {
            if (exists && java.nio.file.Files.readSymbolicLink(p).toString() == SHIM_PATH) return
            link.parentFile?.mkdirs()
            if (exists) java.nio.file.Files.delete(p)
            else if (link.exists()) return // a real file the user put there: never replace it
            java.nio.file.Files.createSymbolicLink(p, java.nio.file.Paths.get(SHIM_PATH))
        } else if (exists && java.nio.file.Files.readSymbolicLink(p).toString() == SHIM_PATH) {
            java.nio.file.Files.delete(p)
        }
    }

    fun isEnabledInRootfs(rootfs: File): Boolean {
        val p = File(rootfs, XDG_OPEN_LINK).toPath()
        return java.nio.file.Files.isSymbolicLink(p) && java.nio.file.Files.readSymbolicLink(p).toString() == SHIM_PATH
    }
}
