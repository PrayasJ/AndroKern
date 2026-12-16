package dev.androkern.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import dev.androkern.installer.update.ApkFacts
import dev.androkern.installer.update.Fingerprints
import dev.androkern.installer.update.ReleaseManifest
import dev.androkern.installer.update.UpdateInstaller
import java.io.File

/** Installs a verified APK through a PackageInstaller session. Android itself refuses a different signer or a lower version. */
class PackageInstallerUpdater(context: Context) : UpdateInstaller {
    private val app = context.applicationContext

    /** "Install unknown apps" must be allowed for AndroKern (a per-app switch in Android settings). */
    override fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    override fun install(apk: File, manifest: ReleaseManifest) {
        val pi = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            // Honored only where Android allows it for an update by the installer of record; otherwise the user gets the confirm screen.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { s ->
                apk.inputStream().use { input -> s.openWrite("androkern.apk", 0, apk.length()).use { out -> input.copyTo(out); s.fsync(out) } }
                val intent = Intent(app, UpdateStatusReceiver::class.java).setPackage(app.packageName)
                // Mutable on purpose: the system adds EXTRA_INTENT (the confirm screen) to it.
                val pending = PendingIntent.getBroadcast(app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                s.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw e
        }
    }

    companion object {
        fun unknownAppsSettingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Package name, version code and signing certificates of an APK file, or null if it is not a readable package. */
        fun inspectApk(context: Context, f: File): ApkFacts? {
            val pm = context.packageManager
            val info = pm.getPackageArchiveInfo(f.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())) ?: return null
            return facts(info)
        }

        fun installedFacts(context: Context): ApkFacts =
            facts(context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())))

        private fun facts(info: android.content.pm.PackageInfo): ApkFacts {
            // The signers the package is signed with now. A multi-signer package is compared as a set.
            val signers = info.signingInfo?.apkContentsSigners.orEmpty().map { Fingerprints.sha256(it.toByteArray()) }.toSet()
            return ApkFacts(info.packageName, info.longVersionCode, signers)
        }
    }
}
