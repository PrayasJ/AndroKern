package dev.androkern.installer.catalog

/** Raised for a malformed or unsafe catalog entry. A bad entry is rejected as a whole, never half-used. */
class CatalogException(message: String) : Exception(message)

/** Parsed `key=value` file: repeated keys make lists, `#` starts a comment, values keep inner `=`. */
class ConfFile(val fields: Map<String, List<String>>) {
    fun one(key: String): String? = fields[key]?.singleOrNull()
    fun req(key: String): String = one(key)?.takeIf { it.isNotBlank() } ?: throw CatalogException("missing or repeated key '$key'")
    fun all(key: String): List<String> = fields[key].orEmpty()

    companion object {
        fun parse(text: String): ConfFile {
            val m = LinkedHashMap<String, MutableList<String>>()
            for ((i, raw) in text.lines().withIndex()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val eq = line.indexOf('=')
                if (eq <= 0) throw CatalogException("line ${i + 1}: expected key=value")
                m.getOrPut(line.substring(0, eq).trim()) { mutableListOf() }.add(line.substring(eq + 1).trim())
            }
            return ConfFile(m)
        }
    }
}

private val ID = Regex("^[a-z0-9][a-z0-9-]{0,40}$")
private val SHA256 = Regex("^[0-9a-f]{64}$")
private val COMMIT = Regex("^[0-9a-f]{40}$")
private val PACKAGE = Regex("^[a-z0-9][a-z0-9+.-]*$")

private fun httpsUrl(what: String, v: String): String {
    if (!v.startsWith("https://")) throw CatalogException("$what must be an https:// URL: $v")
    if (v.any { it.isWhitespace() }) throw CatalogException("$what contains whitespace")
    return v
}

private fun id(c: ConfFile): String = c.req("id").also { if (!ID.matches(it)) throw CatalogException("bad id '$it'") }

private fun packages(c: ConfFile): List<String> = c.all("package").onEach { if (!PACKAGE.matches(it)) throw CatalogException("bad package name '$it'") }

data class Distro(
    val id: String, val name: String, val version: String, val arch: String, val format: String,
    val rootfsUrl: String, val rootfsSha256: String, val rootfsSize: Long,
    val packages: List<String>, val diskMb: Int,
) {
    companion object {
        fun parse(c: ConfFile): Distro {
            val sha = c.req("rootfs.sha256")
            if (!SHA256.matches(sha)) throw CatalogException("rootfs.sha256 must be 64 lowercase hex characters")
            val size = c.req("rootfs.size").toLongOrNull()?.takeIf { it > 0 } ?: throw CatalogException("rootfs.size must be a positive number")
            val format = c.req("format").also { if (it != "tar.gz") throw CatalogException("unsupported format '$it'") }
            val arch = c.req("arch").also { if (it != "arm64") throw CatalogException("unsupported arch '$it'") }
            return Distro(id(c), c.req("name"), c.req("version"), arch, format, httpsUrl("rootfs.url", c.req("rootfs.url")), sha, size,
                packages(c), c.req("disk.mb").toIntOrNull() ?: throw CatalogException("disk.mb must be a number"))
        }
    }
}

/** A file the add-on writes into the guest. [content] is read from the catalog when the add-on is parsed. */
data class AddonFile(val dest: String, val executable: Boolean, val content: String)

data class Addon(
    val id: String, val name: String, val requires: String, val packages: List<String>, val diskMb: Int, val ramMb: Int,
    /** Recorded as the component version; raising it makes the app refresh the installed [files]. */
    val version: Int = 1,
    val files: List<AddonFile> = emptyList(),
) {
    companion object {
        /** [reader] resolves catalog-relative paths named by `file=` entries. */
        fun parse(c: ConfFile, reader: (String) -> String = { throw CatalogException("no reader for $it") }): Addon {
            val files = c.all("file").map { v ->
                val p = v.split('|')
                if (p.size != 3) throw CatalogException("file must be source|guest-path|mode: $v")
                val dest = p[1]
                if (!dest.startsWith("/opt/androkern/") || ".." in dest.split('/') || dest.endsWith("/") || "//" in dest) throw CatalogException("add-on files go under /opt/androkern/: $dest")
                if (p[0].startsWith("/") || ".." in p[0].split('/')) throw CatalogException("bad file source '${p[0]}'")
                if (p[2] != "644" && p[2] != "755") throw CatalogException("file mode must be 644 or 755: $v")
                AddonFile(dest, p[2] == "755", reader(p[0]))
            }
            if (files.map { it.dest }.toSet().size != files.size) throw CatalogException("duplicate add-on file destination")
            return Addon(id(c), c.req("name"), c.req("requires"), packages(c),
                c.req("disk.mb").toIntOrNull() ?: throw CatalogException("disk.mb must be a number"),
                c.req("ram.mb").toIntOrNull() ?: throw CatalogException("ram.mb must be a number"),
                c.one("version")?.toIntOrNull() ?: 1, files)
        }
    }
}

/** A downloadable guest component (the private Mesa build) that unpacks to one directory under /opt. */
data class GpuComponent(
    val id: String, val name: String, val version: String, val requires: String,
    val url: String, val sha256: String, val size: Long, val diskMb: Int, val extractTo: String,
) {
    /** [extractTo] without the leading slash, relative to the guest root. */
    val extractRel: String get() = extractTo.removePrefix("/")

    companion object {
        fun parse(c: ConfFile): GpuComponent {
            val sha = c.req("sha256")
            if (!SHA256.matches(sha)) throw CatalogException("sha256 must be 64 lowercase hex characters")
            val size = c.req("size").toLongOrNull()?.takeIf { it > 0 } ?: throw CatalogException("size must be a positive number")
            val to = c.req("extract.to")
            // exactly /opt/<name>: the swap renames that one directory, so nothing else may be touched
            if (!Regex("^/opt/[A-Za-z0-9][A-Za-z0-9._-]*$").matches(to)) throw CatalogException("extract.to must be /opt/<name>: $to")
            val version = c.req("version").also { if (!Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$").matches(it)) throw CatalogException("bad version '$it'") }
            return GpuComponent(id(c), c.req("name"), version, c.req("requires"), httpsUrl("url", c.req("url")), sha, size,
                c.req("disk.mb").toIntOrNull() ?: throw CatalogException("disk.mb must be a number"), to)
        }
    }
}

/** A git checkout pinned to a commit; the installer verifies HEAD equals [commit] after cloning. */
data class GitComponent(val name: String, val url: String, val commit: String, val dest: String)

data class ShellProfile(
    val id: String, val name: String, val packages: List<String>, val components: List<GitComponent>,
    val plugins: List<String>, val theme: String?,
) {
    companion object {
        fun parse(c: ConfFile): ShellProfile {
            val comps = c.all("component").map { v ->
                val p = v.split('|')
                if (p.size != 4) throw CatalogException("component must be name|url|commit|dest: $v")
                if (!COMMIT.matches(p[2])) throw CatalogException("component '${p[0]}' needs a full 40-hex commit, got '${p[2]}'")
                if (p[3].startsWith("/") || ".." in p[3].split('/')) throw CatalogException("component '${p[0]}' destination must be a relative path inside the home")
                GitComponent(p[0], httpsUrl("component url", p[1]), p[2], p[3])
            }
            val plugins = c.all("plugin").onEach { if (!Regex("^[A-Za-z0-9_-]+$").matches(it)) throw CatalogException("bad plugin name '$it'") }
            return ShellProfile(id(c), c.req("name"), packages(c), comps, plugins, c.one("theme"))
        }
    }
}

data class FontFile(val name: String, val sha256: String, val size: Long)

data class FontSet(val id: String, val name: String, val baseUrl: String, val licenseUrl: String, val files: List<FontFile>) {
    companion object {
        fun parse(c: ConfFile): FontSet {
            val files = c.all("file").map { v ->
                val p = v.split('|')
                if (p.size != 3 || !SHA256.matches(p[1]) || p[2].toLongOrNull() == null) throw CatalogException("font file must be name|sha256|size: $v")
                if ('/' in p[0] || p[0].startsWith(".")) throw CatalogException("bad font file name '${p[0]}'")
                FontFile(p[0], p[1], p[2].toLong())
            }
            if (files.isEmpty()) throw CatalogException("no font files")
            return FontSet(id(c), c.req("name"), httpsUrl("base.url", c.req("base.url")), httpsUrl("license.url", c.req("license.url")), files)
        }
    }
}

enum class AppGroup(val label: String) { BROWSER("Web browser"), EDITOR("Code editor") }

/**
 * Fingerprint of the primary key of an ASCII-armored OpenPGP public key (version 4: SHA-1 over 0x99, the 2-byte length and the
 * key packet body). Used to check that a key file shipped in the catalog is the key the catalog says it is, without needing gpg.
 */
object PgpKey {
    fun fingerprint(armored: String): String {
        val lines = armored.lines().map { it.trim() }
        val begin = lines.indexOfFirst { it.startsWith("-----BEGIN PGP PUBLIC KEY BLOCK") }
        val end = lines.indexOfFirst { it.startsWith("-----END PGP PUBLIC KEY BLOCK") }
        if (begin < 0 || end <= begin) throw CatalogException("not an armored OpenPGP public key")
        val body = lines.subList(begin + 1, end)
        val blank = body.indexOfFirst { it.isEmpty() }
        val data = body.drop(blank + 1).filter { it.isNotEmpty() && !it.startsWith("=") }.joinToString("")
        val b = try { java.util.Base64.getDecoder().decode(data) } catch (e: IllegalArgumentException) { throw CatalogException("key is not valid base64") }
        if (b.size < 4) throw CatalogException("key too short")
        val tag = b[0].toInt() and 0xff
        if (tag and 0x80 == 0) throw CatalogException("not an OpenPGP packet")
        val type: Int; val hdr: Int; val len: Int
        if (tag and 0x40 != 0) {
            type = tag and 0x3f
            val l0 = b[1].toInt() and 0xff
            when {
                l0 < 192 -> { len = l0; hdr = 2 }
                l0 < 224 -> { len = ((l0 - 192) shl 8) + (b[2].toInt() and 0xff) + 192; hdr = 3 }
                else -> throw CatalogException("unsupported packet length")
            }
        } else {
            type = (tag shr 2) and 0xf
            when (tag and 3) {
                0 -> { len = b[1].toInt() and 0xff; hdr = 2 }
                1 -> { len = ((b[1].toInt() and 0xff) shl 8) or (b[2].toInt() and 0xff); hdr = 3 }
                else -> throw CatalogException("unsupported packet length")
            }
        }
        if (type != 6) throw CatalogException("the first packet is not a public key")
        if (hdr + len > b.size || b[hdr].toInt() != 4) throw CatalogException("only version 4 keys are supported")
        val md = java.security.MessageDigest.getInstance("SHA-1")
        md.update(0x99.toByte()); md.update((len shr 8).toByte()); md.update(len.toByte()); md.update(b, hdr, len)
        return md.digest().joinToString("") { "%02X".format(it) }
    }
}

/** A signed apt repository an app installs from. [keyContent] was checked against [keyFingerprint] when the app was parsed. */
data class AptRepo(
    val name: String, val uri: String, val suite: String, val component: String,
    val keyPath: String, val keyContent: String, val keyFingerprint: String,
) {
    /** Where the armored key and the source entry go inside the guest. */
    val guestKey: String get() = "/opt/androkern/share/keys/$name.asc"
    val guestSources: String get() = "/etc/apt/sources.list.d/androkern-$name.sources"
    val sourcesText: String get() = "Types: deb\nURIs: $uri\nSuites: $suite\nComponents: $component\nArchitectures: arm64\nSigned-By: $guestKey\n"
}

/** A release tarball pinned by checksum, unpacked to [extractTo] (`/opt/androkern-apps/<id>`). */
data class TarballSource(val version: String, val url: String, val sha256: String, val size: Long, val check: String, val extractTo: String) {
    val extractRel: String get() = extractTo.removePrefix("/")
}

/** A file written into the guest next to an app (a package default the vendor's installer would otherwise create itself). */
data class GuestFile(val path: String, val content: String)

/**
 * An optional app of the desktop add-on (browser or code editor). Installed either from apt ([packages], optionally from a
 * signed [repo]) or from a checksum-pinned [tarball] (plus the [packages] it needs from the system).
 */
data class App(
    val id: String, val group: AppGroup, val name: String, val note: String,
    val packages: List<String>, val repo: AptRepo?, val tarball: TarballSource?,
    val preseed: List<String>, val etcFiles: List<GuestFile>, val diskMb: Int,
) {
    companion object {
        private val DEBCONF = Regex("^[a-z0-9][a-z0-9+.-]* [a-z0-9][a-z0-9/+._-]* (boolean|string|select) [A-Za-z0-9/+._-]+$")
        private val NAME = Regex("^[a-z0-9][a-z0-9-]{0,30}$")
        private val TOKEN = Regex("^[a-z0-9][a-z0-9._-]*$")
        private val FINGERPRINT = Regex("^[0-9A-F]{40}$")

        fun parse(c: ConfFile, reader: (String) -> String): App {
            val id = id(c)
            val group = when (c.req("group")) { "browser" -> AppGroup.BROWSER; "editor" -> AppGroup.EDITOR; else -> throw CatalogException("group must be browser or editor") }
            val packages = packages(c)
            val repo = c.one("repo.name")?.let {
                if (!NAME.matches(it)) throw CatalogException("bad repo.name '$it'")
                val uri = httpsUrl("repo.uri", c.req("repo.uri"))
                val suite = c.req("repo.suite").also { s -> if (!TOKEN.matches(s)) throw CatalogException("bad repo.suite '$s'") }
                val comp = c.req("repo.component").also { s -> if (!TOKEN.matches(s)) throw CatalogException("bad repo.component '$s'") }
                val keyPath = c.req("repo.key")
                if (keyPath.startsWith("/") || ".." in keyPath.split('/') || !keyPath.endsWith(".asc")) throw CatalogException("bad repo.key '$keyPath'")
                val fp = c.req("repo.key.fingerprint").also { f -> if (!FINGERPRINT.matches(f)) throw CatalogException("repo.key.fingerprint must be 40 uppercase hex characters") }
                val key = reader(keyPath)
                val actual = PgpKey.fingerprint(key)
                if (actual != fp) throw CatalogException("$keyPath has fingerprint $actual, the catalog pins $fp")
                AptRepo(it, uri, suite, comp, keyPath, key, fp)
            }
            val tarball = c.one("tarball.url")?.let {
                val sha = c.req("tarball.sha256").also { s -> if (!SHA256.matches(s)) throw CatalogException("tarball.sha256 must be 64 lowercase hex characters") }
                val size = c.req("tarball.size").toLongOrNull()?.takeIf { s -> s > 0 } ?: throw CatalogException("tarball.size must be a positive number")
                val version = c.req("tarball.version").also { v -> if (!TOKEN.matches(v)) throw CatalogException("bad tarball.version '$v'") }
                val check = c.req("tarball.check").also { p -> if (p.startsWith("/") || ".." in p.split('/') || p.endsWith("/")) throw CatalogException("bad tarball.check '$p'") }
                val to = c.req("extract.to")
                if (to != "/opt/androkern-apps/$id") throw CatalogException("extract.to must be /opt/androkern-apps/$id: $to")
                TarballSource(version, httpsUrl("tarball.url", it), sha, size, check, to)
            }
            if (repo != null && tarball != null) throw CatalogException("an app comes from a repository or a tarball, not both")
            if (repo == null && tarball == null && packages.isEmpty()) throw CatalogException("app '$id' installs nothing")
            val preseed = c.all("preseed").onEach { if (!DEBCONF.matches(it)) throw CatalogException("bad preseed line '$it'") }
            val etc = c.all("etc.file").map { v ->
                val p = v.split('|', limit = 2)
                if (p.size != 2 || !Regex("^/etc/default/[a-z0-9][a-z0-9._-]*$").matches(p[0])) throw CatalogException("etc.file must be /etc/default/<name>|<one line>: $v")
                if (p[1].any { ch -> ch.isISOControl() }) throw CatalogException("etc.file content must be one printable line")
                GuestFile(p[0], p[1] + "\n")
            }
            return App(id, group, c.req("name"), c.req("note"), packages, repo, tarball, preseed, etc,
                c.req("disk.mb").toIntOrNull() ?: throw CatalogException("disk.mb must be a number"))
        }
    }
}

/** All entries the app ships. [reader] maps a catalog-relative path (`distros/debian.conf`) to its text. */
class Catalog(private val reader: (String) -> String) {
    val debian: Distro by lazy { Distro.parse(ConfFile.parse(reader("distros/debian.conf"))) }
    val guiXfce: Addon by lazy { Addon.parse(ConfFile.parse(reader("addons/gui-xfce.conf")), reader).also { if (it.requires != debian.id) throw CatalogException("add-on requires unknown distro ${it.requires}") } }
    val gpuMesa: GpuComponent by lazy { GpuComponent.parse(ConfFile.parse(reader("components/gpu-mesa.conf"))).also { if (it.requires != guiXfce.id) throw CatalogException("component requires unknown add-on ${it.requires}") } }
    val zsh: ShellProfile by lazy { ShellProfile.parse(ConfFile.parse(reader("shells/zsh.conf"))) }
    val bash: ShellProfile by lazy { ShellProfile.parse(ConfFile.parse(reader("shells/bash.conf"))) }
    /** The optional apps (browsers, editors) in display order. Each belongs to the desktop add-on; see `apps/index.conf`. */
    val apps: List<App> by lazy {
        val ids = ConfFile.parse(reader("apps/index.conf")).all("app")
        if (ids.toSet().size != ids.size) throw CatalogException("duplicate app in apps/index.conf")
        ids.map { id -> App.parse(ConfFile.parse(reader("apps/$id.conf")), reader).also { if (it.id != id) throw CatalogException("apps/$id.conf declares id ${it.id}") } }
    }
    fun app(id: String): App? = apps.firstOrNull { it.id == id }
    val fonts: FontSet by lazy { FontSet.parse(ConfFile.parse(reader("fonts.conf"))) }
    /** The Look Studio options (`catalog/looks/`, docs/LOOK-STUDIO-SPEC.md). */
    val looks: LookCatalog by lazy { LookCatalog.parse(reader) }
}
