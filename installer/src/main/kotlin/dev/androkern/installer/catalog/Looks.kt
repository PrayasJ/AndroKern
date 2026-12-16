package dev.androkern.installer.catalog

/**
 * The Look Studio catalog (`catalog/looks/`, docs/LOOK-STUDIO-SPEC.md section 2): areas, their options, accent colours. Parsing is strict in
 * the same way as the apps catalog: a malformed option is rejected as a whole, a name or url that could smuggle shell syntax never gets through.
 */
enum class LiveMode { LIVE, RESTART_APPS, RESTART_DESKTOP }
enum class AccentMode { FREE, ADW_ONLY, FIXED }

/** `area:id` reference between options. */
data class OptionRef(val area: String, val id: String) {
    override fun toString() = "$area:$id"
    companion object {
        fun parse(v: String): OptionRef {
            val p = v.split(':')
            if (p.size != 2 || !LookIds.ID.matches(p[0]) || !LookIds.ID.matches(p[1])) throw CatalogException("bad option reference '$v'")
            return OptionRef(p[0], p[1])
        }
    }
}

object LookIds {
    val ID = Regex("^[a-z0-9][a-z0-9-]{0,40}$")
    val HEX = Regex("^#[0-9A-Fa-f]{6}$")
    /** Where a pinned download may unpack (themes, icons, fonts); nothing else in the guest is ever written by an option. */
    val DOWNLOAD_DIRS = setOf("/usr/share/themes", "/usr/share/icons", "/usr/share/fonts/truetype")
    const val DATA_ROOT = "/opt/androkern/share/looks"
}

/** A pinned tarball (`.tar.gz`, `.tar.xz`) unpacked in the guest into [guestDir]; sha256 and size are verified before anything is unpacked. */
data class LookDownload(val url: String, val sha256: String, val size: Long, val guestDir: String) {
    val fileName: String get() = url.substringAfterLast('/').substringBefore('?')
}

data class LookFile(val source: String, val dest: String, val executable: Boolean, val content: String)

data class LookOption(
    val id: String, val area: String, val title: String, val note: String, val rank: Int, val licence: String, val source: String?,
    val swatch: List<String>, val packages: List<String>, val downloads: List<LookDownload>, val diskMb: Int, val downloadMb: Int, val builtin: Boolean,
    val forcesAppearance: String?, val requires: List<OptionRef>, val conflicts: List<OptionRef>, val suggests: List<OptionRef>, val accentMode: AccentMode,
    val recipe: Map<String, String>, val files: List<LookFile>,
    /** The option conf as written, copied into the guest so `androkern-look` needs nothing else. */
    val rawConf: String,
) {
    val ref: OptionRef get() = OptionRef(area, id)
    /** True when selecting it costs a download or an install (not built in, has packages or a pinned download). */
    val needsInstall: Boolean get() = !builtin && (packages.isNotEmpty() || downloads.isNotEmpty())
    val guestConf: String get() = "${LookIds.DATA_ROOT}/$area/$id.conf"

    companion object {
        private val PACKAGE = Regex("^[a-z0-9][a-z0-9+.-]*$")
        private val SHA256 = Regex("^[0-9a-f]{64}$")
        /** What a recipe value may contain: no quoting, expansion or control characters (the guest script never evals, this is the second lock). */
        private val SAFE_VALUE = Regex("^[^\\u0000-\\u001f'\"`$\\\\]*$")

        fun parse(areaId: String, c: ConfFile, text: String, reader: (String) -> String): LookOption {
            for (k in listOf("id", "area", "title", "note", "rank", "licence", "source", "swatch", "disk.mb", "download.mb", "builtin", "forces.appearance", "accent"))
                if ((c.fields[k]?.size ?: 0) > 1) throw CatalogException("key '$k' is repeated")
            val id = c.req("id").also { if (!LookIds.ID.matches(it)) throw CatalogException("bad id '$it'") }
            if (c.req("area") != areaId) throw CatalogException("option $id declares area ${c.one("area")}, expected $areaId")
            val pkgs = c.all("package").onEach { if (!PACKAGE.matches(it)) throw CatalogException("bad package name '$it'") }
            val downloads = c.all("download").map { v ->
                val p = v.split('|')
                if (p.size != 4) throw CatalogException("download must be url|sha256|size|guest-dir: $v")
                if (!p[0].startsWith("https://") || p[0].any { it.isWhitespace() }) throw CatalogException("download url must be https:// without spaces: ${p[0]}")
                if (!(p[0].endsWith(".tar.xz") || p[0].endsWith(".tar.gz"))) throw CatalogException("download must be a .tar.xz or .tar.gz: ${p[0]}")
                if (!SHA256.matches(p[1])) throw CatalogException("download sha256 must be 64 lowercase hex characters")
                val size = p[2].toLongOrNull()?.takeIf { it > 0 } ?: throw CatalogException("download size must be a positive number")
                if (p[3] !in LookIds.DOWNLOAD_DIRS) throw CatalogException("download goes to one of ${LookIds.DOWNLOAD_DIRS}: ${p[3]}")
                LookDownload(p[0], p[1], size, p[3])
            }
            val files = c.all("file").map { v ->
                val p = v.split('|')
                if (p.size != 3) throw CatalogException("file must be source|guest-path|mode: $v")
                if (p[0].startsWith("/") || ".." in p[0].split('/')) throw CatalogException("bad file source '${p[0]}'")
                if (!p[1].startsWith("${LookIds.DATA_ROOT}/") || ".." in p[1].split('/') || p[1].endsWith("/") || "//" in p[1]) throw CatalogException("option files go under ${LookIds.DATA_ROOT}/: ${p[1]}")
                if (p[2] != "644" && p[2] != "755") throw CatalogException("file mode must be 644 or 755: $v")
                LookFile(p[0], p[1], p[2] == "755", reader(p[0]))
            }
            val swatch = c.one("swatch")?.split(',')?.map { it.trim() }.orEmpty().onEach { if (!LookIds.HEX.matches(it)) throw CatalogException("bad swatch colour '$it'") }
            val forces = c.one("forces.appearance")?.also { if (it != "dark" && it != "light") throw CatalogException("forces.appearance must be dark or light") }
            val accent = when (val a = c.one("accent") ?: "free") { "free" -> AccentMode.FREE; "adw-only" -> AccentMode.ADW_ONLY; "fixed" -> AccentMode.FIXED; else -> throw CatalogException("bad accent mode '$a'") }
            val recipe = LinkedHashMap<String, String>()
            for ((k, vs) in c.fields) if (k.startsWith("r.")) {
                val v = vs.singleOrNull() ?: throw CatalogException("recipe key $k repeated")
                if (!Regex("^r\\.[A-Za-z0-9._-]+$").matches(k)) throw CatalogException("bad recipe key '$k'")
                if (!SAFE_VALUE.matches(v)) throw CatalogException("recipe value of $k contains a forbidden character")
                recipe[k.removePrefix("r.")] = v
            }
            if (c.one("title") == null) throw CatalogException("option $id has no title")
            return LookOption(
                id, areaId, c.req("title"), c.one("note") ?: "", c.one("rank")?.toIntOrNull() ?: 99, c.one("licence") ?: "", c.one("source"),
                swatch, pkgs, downloads, c.one("disk.mb")?.toIntOrNull() ?: 0, c.one("download.mb")?.toIntOrNull() ?: 0, c.one("builtin") == "1",
                forces, c.all("requires").map(OptionRef::parse), c.all("conflicts").map(OptionRef::parse), c.all("suggests").map(OptionRef::parse),
                accent, recipe, files, text,
            )
        }
    }
}

data class LookArea(val id: String, val title: String, val note: String, val live: LiveMode, val default: String, val options: List<LookOption>) {
    fun option(id: String): LookOption? = options.firstOrNull { it.id == id }
    val defaultOption: LookOption get() = option(default)!!
}

/** [hex] is the colour for dark surfaces, [lightHex] the darker one for light surfaces (both >= 4.5:1 on their surface, docs/LOOK-OPTIONS.md 9); [adwName] is the nearest libadwaita accent. */
data class Accent(val id: String, val name: String, val hex: String, val adwName: String, val lightHex: String = hex)

class LookCatalog(val areas: List<LookArea>, val accents: List<Accent>, val adwaitaScss: String) {
    fun area(id: String): LookArea? = areas.firstOrNull { it.id == id }
    fun option(ref: OptionRef): LookOption? = area(ref.area)?.option(ref.id)
    fun option(area: String, id: String): LookOption? = area(area)?.option(id)
    val allOptions: List<LookOption> get() = areas.flatMap { it.options }
    val defaultAccent: String get() = accents.first().hex

    /** Every guest file the engine keeps in sync: option confs, option data files, the SCSS bundle. Guest path to content. */
    fun dataFiles(): Map<String, String> = buildMap {
        for (o in allOptions) { put(o.guestConf, o.rawConf); for (f in o.files) put(f.dest, f.content) }
        put("${LookIds.DATA_ROOT}/adwaita.scss", adwaitaScss)
    }

    companion object {
        fun parse(reader: (String) -> String): LookCatalog {
            val areaIds = ConfFile.parse(reader("looks/index.conf")).all("area")
            if (areaIds.toSet().size != areaIds.size) throw CatalogException("duplicate area in looks/index.conf")
            val areas = areaIds.map { aid ->
                if (!LookIds.ID.matches(aid)) throw CatalogException("bad area id '$aid'")
                val idx = ConfFile.parse(reader("looks/$aid/index.conf"))
                val live = when (val l = idx.req("live")) { "live" -> LiveMode.LIVE; "restart-apps" -> LiveMode.RESTART_APPS; "restart-desktop" -> LiveMode.RESTART_DESKTOP; else -> throw CatalogException("bad live mode '$l'") }
                val ids = idx.all("option")
                if (ids.isEmpty() || ids.toSet().size != ids.size) throw CatalogException("area $aid has no options or lists one twice")
                val options = ids.map { oid ->
                    val text = reader("looks/$aid/$oid.conf")
                    LookOption.parse(aid, ConfFile.parse(text), text, reader).also { if (it.id != oid) throw CatalogException("looks/$aid/$oid.conf declares id ${it.id}") }
                }
                val default = idx.req("default")
                if (options.none { it.id == default }) throw CatalogException("area $aid: default '$default' is not an option")
                LookArea(aid, idx.req("title"), idx.one("note") ?: "", live, default, options)
            }
            val accents = ConfFile.parse(reader("looks/accents.conf")).all("accent").map { v ->
                val p = v.split('|')
                if (p.size !in 4..5 || !LookIds.ID.matches(p[0]) || !LookIds.HEX.matches(p[2]) || !LookIds.ID.matches(p[3]) || (p.size == 5 && !LookIds.HEX.matches(p[4]))) throw CatalogException("accent must be id|name|#hex|adwaita-name[|#hex for light]: $v")
                Accent(p[0], p[1], p[2].uppercase(), p[3], (p.getOrNull(4) ?: p[2]).uppercase())
            }
            if (accents.isEmpty()) throw CatalogException("no accents")
            val cat = LookCatalog(areas, accents, reader("looks/data/adwaita.scss"))
            // references between options must point somewhere
            for (o in cat.allOptions) for (r in o.requires + o.conflicts + o.suggests) if (cat.option(r) == null) throw CatalogException("${o.ref} refers to unknown option $r")
            for (o in cat.allOptions) for (r in o.requires) {
                val t = cat.option(r)!!
                if (o.forcesAppearance != null && t.forcesAppearance != null && t.forcesAppearance != o.forcesAppearance) throw CatalogException("${o.ref} and required $r force different appearances")
            }
            if (cat.areas.none { it.id == "appearance" }) throw CatalogException("the appearance area is required")
            return cat
        }
    }
}
