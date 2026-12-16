package dev.androkern.app.audio

import android.content.Context
import android.util.Log
import dev.androkern.installer.Layout
import java.io.File

/** Counts who needs the audio pipe (the desktop session, terminal sessions). Pure, unit tested. */
class OwnerSet {
    private val owners = LinkedHashSet<String>()
    /** True when [owner] is the first. */
    fun add(owner: String): Boolean { val first = owners.isEmpty(); owners += owner; return first }
    /** True when this removal emptied the set. */
    fun remove(owner: String): Boolean = owners.remove(owner) && owners.isEmpty()
    val isEmpty: Boolean get() = owners.isEmpty()
}

/**
 * Entry point for the rest of the app: the desktop and terminal sessions call [acquire] when they start and [release]
 * when they end; the audio pipe is served while at least one of them is alive. Never throws into the caller: a broken
 * audio path must not stop a desktop from starting.
 *
 * Guest side: `runtime/session/androkern-audio.conf` makes PipeWire write PCM into `/tmp/xdg/androkern-audio.pcm`, which
 * is [pipeFile] under the rootfs. Settings come from `files/androkern-audio.conf` (see [AudioSettings]).
 */
object AudioBridge {
    const val PIPE_NAME = "androkern-audio.pcm"
    const val SETTINGS_FILE = "androkern-audio.conf"
    private const val TAG = "AndroKernAudio"

    private val owners = OwnerSet()
    private var player: AudioPlayer? = null

    fun pipeFile(layout: Layout): File = File(File(layout.rootfs, "tmp/xdg"), PIPE_NAME)

    fun settings(context: Context): AudioSettings =
        AudioSettings.parse(runCatching { File(context.filesDir, SETTINGS_FILE).takeIf { it.isFile }?.readText() }.getOrNull())

    @Synchronized fun acquire(context: Context, layout: Layout, owner: String) {
        val first = owners.add(owner)
        if (!first && player != null) return
        try {
            val settings = settings(context)
            if (!settings.enabled) return
            player = AudioPlayer(context.applicationContext, pipeFile(layout), settings).also { it.start() }
        } catch (e: Throwable) {
            Log.w(TAG, "audio bridge could not start", e)
            player = null
        }
    }

    @Synchronized fun release(owner: String) {
        if (!owners.remove(owner)) return
        runCatching { player?.stop() }
        player = null
    }

    /** Diagnostics for a status line, or null when audio is not running. */
    @Synchronized fun stats(): AudioStats? = player?.stats()
}
