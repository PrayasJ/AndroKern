package dev.androkern.installer.update

/** Release channel. `stable` never sees pre-releases; `beta` sees both and takes the highest version code. */
enum class Channel(val id: String) {
    STABLE("stable"), BETA("beta");
    companion object { fun parse(s: String): Channel = values().firstOrNull { it.id == s } ?: throw JsonException("unknown channel '$s'") }
}

/**
 * The small JSON document attached to every release (`androkern-update.json`), written by .github/workflows/release.yml.
 * Everything the updater needs to decide and verify; see docs/RELEASING.md for the schema.
 *
 * - [minFromVersionCode]: the lowest installed version code that may update directly to this release. An older install
 *   has to go through an intermediate release first (a data migration that cannot jump that far).
 * - [certSha256]: SHA-256 fingerprint of the APK signing certificate (lowercase hex, 64 chars). The updater additionally
 *   requires it to equal the signer of the app that is installed, so a manifest alone can never switch the signing key.
 */
data class ReleaseManifest(
    val schema: Int,
    val applicationId: String,
    val versionName: String,
    val versionCode: Long,
    val minFromVersionCode: Long,
    val channel: Channel,
    val changelog: String,
    val apkName: String,
    val apkSha256: String,
    val apkSize: Long,
    val certSha256: String,
) {
    companion object {
        const val SCHEMA = 1
        const val FILE_NAME = "androkern-update.json"
        const val MAX_CHANGELOG = 20_000
        const val MAX_APK_BYTES = 2L * 1024 * 1024 * 1024

        /** Strict: any missing or malformed field is an error, never a default. */
        fun parse(text: String): ReleaseManifest {
            val o = Json.parse(text).asObj("manifest")
            val schema = o.long("schema").toInt()
            if (schema != SCHEMA) throw JsonException("unsupported manifest schema $schema")
            val apk = o["apk"].asObj("apk")
            val m = ReleaseManifest(
                schema = schema,
                applicationId = o.str("applicationId"),
                versionName = o.str("versionName"),
                versionCode = o.long("versionCode"),
                minFromVersionCode = o.longOrNull("minFromVersionCode") ?: 1L,
                channel = Channel.parse(o.str("channel")),
                changelog = o.strOrNull("changelog") ?: "",
                apkName = apk.str("name"),
                apkSha256 = Fingerprints.normalize(apk.str("sha256")) ?: throw JsonException("apk.sha256 is not a SHA-256 hex digest"),
                apkSize = apk.long("size"),
                certSha256 = Fingerprints.normalize(o.str("certSha256")) ?: throw JsonException("certSha256 is not a SHA-256 hex digest"),
            )
            m.validate()
            return m
        }
    }

    private fun validate() {
        if (!Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+").matches(applicationId)) throw JsonException("bad applicationId")
        if (!Regex("[0-9A-Za-z][0-9A-Za-z._+-]{0,63}").matches(versionName)) throw JsonException("bad versionName")
        if (versionCode < 1 || versionCode > 2_100_000_000L) throw JsonException("versionCode out of range")
        if (minFromVersionCode < 1 || minFromVersionCode > versionCode) throw JsonException("minFromVersionCode must be between 1 and versionCode")
        if (!Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}\\.apk").matches(apkName)) throw JsonException("bad apk name")
        if (apkSize < 1 || apkSize > MAX_APK_BYTES) throw JsonException("apk.size out of range")
        if (changelog.length > MAX_CHANGELOG) throw JsonException("changelog too long")
    }
}

/** SHA-256 fingerprints: accept `AA:BB:..` or plain hex in either case, compare as lowercase hex without separators. */
object Fingerprints {
    fun normalize(s: String): String? {
        val t = s.trim().replace(":", "").lowercase()
        return if (t.length == 64 && t.all { it in '0'..'9' || it in 'a'..'f' }) t else null
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun sha256(bytes: ByteArray): String = hex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
}
