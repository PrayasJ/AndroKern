package dev.androkern.installer.files

import dev.androkern.installer.Layout
import dev.androkern.installer.guest.Accounts
import java.io.File

/**
 * What the guest sees of Android storage, as proot binds (pure: the app passes the real host paths).
 *
 *  - `~/shared`   the app's own shared folder (`Android/data/<pkg>/files/shared`). Needs no permission, always offered.
 *  - `~/Android`  all of shared storage (`/storage/emulated/0`), only when the user granted "All files access".
 *
 * Both are bound INTO the user's home, so the guest keeps one tree and nothing outside the home is writable by
 * accident. The mount points are empty directories in the real home (created here); they are tiny and a home backup
 * contains only those empty directories, never the shared files (proot binds are invisible to the host's tar).
 */
object SharedStorage {
    const val SHARED_NAME = "shared"
    const val ALL_FILES_NAME = "Android"

    /** Where the app's shared folder lives, under the app's external files dir (the caller passes `getExternalFilesDir(null)`). */
    fun sharedDir(externalFilesDir: File?): File? = externalFilesDir?.let { File(it, SHARED_NAME) }

    /**
     * Binds to add to the proot command for [user]. A bind whose source is missing is left out (an unmounted card
     * or a revoked permission must not stop the shell from starting).
     */
    fun binds(user: String, sharedDir: File?, allFilesRoot: File?, allFilesGranted: Boolean): List<Pair<String, String>> {
        require(Accounts.validateUsername(user) == null) { "invalid username" }
        val out = ArrayList<Pair<String, String>>()
        if (sharedDir != null && sharedDir.isDirectory) out += sharedDir.path to "/home/$user/$SHARED_NAME"
        if (allFilesGranted && allFilesRoot != null && allFilesRoot.isDirectory) out += allFilesRoot.path to "/home/$user/$ALL_FILES_NAME"
        return out
    }

    /** Creates the shared folder and the mount-point directories inside the user's home. Best effort; returns true when the shared folder is usable. */
    fun prepare(layout: Layout, user: String, sharedDir: File?): Boolean {
        for (n in listOf(SHARED_NAME, ALL_FILES_NAME)) File(File(layout.home, user), n).mkdirs()
        if (sharedDir == null) return false
        return (sharedDir.isDirectory || sharedDir.mkdirs()) && sharedDir.canWrite()
    }
}
