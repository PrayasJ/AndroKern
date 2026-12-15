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

/** All entries the app ships. [reader] maps a catalog-relative path (`distros/debian.conf`) to its text. */
class Catalog(private val reader: (String) -> String) {
    val debian: Distro by lazy { Distro.parse(ConfFile.parse(reader("distros/debian.conf"))) }
    val guiXfce: Addon by lazy { Addon.parse(ConfFile.parse(reader("addons/gui-xfce.conf")), reader).also { if (it.requires != debian.id) throw CatalogException("add-on requires unknown distro ${it.requires}") } }
    val gpuMesa: GpuComponent by lazy { GpuComponent.parse(ConfFile.parse(reader("components/gpu-mesa.conf"))).also { if (it.requires != guiXfce.id) throw CatalogException("component requires unknown add-on ${it.requires}") } }
    val zsh: ShellProfile by lazy { ShellProfile.parse(ConfFile.parse(reader("shells/zsh.conf"))) }
    val bash: ShellProfile by lazy { ShellProfile.parse(ConfFile.parse(reader("shells/bash.conf"))) }
    val fonts: FontSet by lazy { FontSet.parse(ConfFile.parse(reader("fonts.conf"))) }
}
