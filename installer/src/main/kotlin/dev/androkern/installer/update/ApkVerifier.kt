package dev.androkern.installer.update

/** What the app reads out of an APK file or out of the installed package (via PackageManager); no parsing here. */
data class ApkFacts(val packageName: String, val versionCode: Long, val signerSha256: Set<String>)

/**
 * Signing-certificate comparison. The trust anchor is the installed app's own signer set: an update is accepted only if
 * the APK is signed by exactly the same certificates. The manifest's pinned fingerprint must agree too, so a manifest
 * for a different key is rejected, and so is an APK that merely claims to be ours. Android enforces the same rule again
 * at install time; this check just fails early and with a readable reason.
 */
object ApkVerifier {
    sealed class Result {
        object Ok : Result()
        data class Rejected(val reason: Reason, val detail: String) : Result()
    }
    enum class Reason { WRONG_PACKAGE, WRONG_VERSION, NO_SIGNATURE, WRONG_CERT, MANIFEST_CERT_MISMATCH, DOWNGRADE }

    fun verify(apk: ApkFacts, installed: ApkFacts, m: ReleaseManifest): Result {
        fun rej(r: Reason, d: String) = Result.Rejected(r, d)
        val apkSigners = apk.signerSha256.mapNotNull { Fingerprints.normalize(it) }.toSet()
        val installedSigners = installed.signerSha256.mapNotNull { Fingerprints.normalize(it) }.toSet()
        if (apk.packageName != installed.packageName || apk.packageName != m.applicationId) return rej(Reason.WRONG_PACKAGE, "package ${apk.packageName}")
        if (apk.versionCode != m.versionCode) return rej(Reason.WRONG_VERSION, "APK is version ${apk.versionCode}, manifest says ${m.versionCode}")
        if (apk.versionCode <= installed.versionCode) return rej(Reason.DOWNGRADE, "APK ${apk.versionCode} is not newer than installed ${installed.versionCode}")
        if (apkSigners.isEmpty() || installedSigners.isEmpty()) return rej(Reason.NO_SIGNATURE, "no signing certificate")
        if (apkSigners != installedSigners) return rej(Reason.WRONG_CERT, "APK signer differs from the installed app's signer")
        if (m.certSha256 !in installedSigners) return rej(Reason.MANIFEST_CERT_MISMATCH, "manifest pins a different certificate")
        return Result.Ok
    }
}
