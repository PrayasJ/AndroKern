package dev.androkern.app.files

import android.content.Context
import android.os.Environment
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.files.SharedStorage
import dev.androkern.installer.files.UrlHandoff
import dev.androkern.installer.guest.ProotConfig
import java.io.File

/** Settings of the Files section (stored in the app state file) and the Android-side facts the guest binds depend on. */
class FilesSettings(private val store: StateStore) {
    constructor(layout: Layout) : this(StateStore(layout))

    /** The user asked for "All files access" (Android may have revoked it since; see [FilesAccess.allFilesGranted]). */
    var allFilesWanted: Boolean
        get() = store.load().get(KEY_ALL_FILES) == "1"
        set(v) { store.update { it.with(KEY_ALL_FILES, if (v) "1" else null) } }

    /** Guest links open in Android's browser. Off by default (Firefox is the guest's own browser). */
    var urlHandoff: Boolean
        get() = store.load().get(KEY_URL) == "1"
        set(v) { store.update { it.with(KEY_URL, if (v) "1" else null) } }

    companion object { const val KEY_ALL_FILES = "files.all-files"; const val KEY_URL = "files.url-handoff" }
}

object FilesAccess {
    /** `Android/data/<pkg>/files/shared`: the per-app shared folder (no permission needed). */
    fun sharedDir(context: Context): File? = SharedStorage.sharedDir(context.applicationContext.getExternalFilesDir(null))

    /** True when the user granted "All files access" (MANAGE_EXTERNAL_STORAGE) in Android's settings. */
    fun allFilesGranted(): Boolean = Environment.isExternalStorageManager()

    /** The guest's view of Android storage as proot binds; also creates the shared folder and the mount points. */
    fun binds(context: Context, layout: Layout, user: String): List<Pair<String, String>> {
        val shared = sharedDir(context)
        SharedStorage.prepare(layout, user, shared)
        return SharedStorage.binds(user, shared, Environment.getExternalStorageDirectory(), allFilesGranted())
    }

    /** The proot configuration every guest launch uses (terminal, desktop): the base plus the file binds. */
    fun prootConfig(context: Context, layout: Layout, user: String): ProotConfig =
        ProotConfig(File(context.applicationInfo.nativeLibraryDir), layout, extraBinds = runCatching { binds(context, layout, user) }.getOrDefault(emptyList()))

    /** Applies the URL hand-off setting to the rootfs and the listener; safe to call at every start. */
    fun syncUrlHandoff(context: Context, layout: Layout) {
        val on = FilesSettings(layout).urlHandoff
        runCatching { UrlHandoff.setEnabledInRootfs(layout.rootfs, on) }
        if (on) UrlHandoffServer.start(context, layout) else UrlHandoffServer.stop()
    }
}
