package dev.androkern.installer.update

import dev.androkern.installer.AppState
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import java.io.File

/** Update settings and bookkeeping, in their own small file so they never race with the main state file's writer. */
class UpdatePrefs(file: File) {
    constructor(layout: Layout) : this(File(layout.state, "update.properties"))
    private val store = StateStore(file)

    private fun read(): AppState = try { store.load() } catch (_: dev.androkern.installer.CorruptStateException) { AppState(schema = 1) }
    private fun write(f: (AppState) -> AppState) { try { store.update { f(it.withSchema(1)) } } catch (_: dev.androkern.installer.CorruptStateException) { store.save(f(AppState(schema = 1))) } }

    var mode: UpdateMode
        get() = UpdateMode.parse(read().get("mode"))
        set(v) = write { it.with("mode", v.id) }
    var channel: Channel
        get() = if (read().get("channel") == "beta") Channel.BETA else Channel.STABLE
        set(v) = write { it.with("channel", v.id) }
    var allowMetered: Boolean
        get() = read().bool("allowMetered")
        set(v) = write { it.with("allowMetered", v.toString()) }
    var lastCheckMs: Long
        get() = read().long("lastCheckMs")
        set(v) = write { it.with("lastCheckMs", v.toString()) }
    var blockedUntilMs: Long
        get() = read().long("blockedUntilMs")
        set(v) = write { it.with("blockedUntilMs", v.toString()) }
    var failures: Int
        get() = read().int("failures")
        set(v) = write { it.with("failures", v.toString()) }
}

/** [ResponseCache] persisted in a directory, written atomically (an interrupted write leaves the old entry). */
class FileResponseCache(private val dir: File) : ResponseCache {
    private fun f(key: String) = File(dir, "release-" + Fingerprints.sha256(key.toByteArray()).take(16) + ".cache")
    override fun get(key: String): CachedResponse? {
        val t = dev.androkern.installer.AtomicFile.readTextOrNull(f(key)) ?: return null
        val nl = t.indexOf('\n'); if (nl <= 0) return null
        return CachedResponse(t.substring(0, nl), t.substring(nl + 1))
    }
    override fun put(key: String, value: CachedResponse) {
        if (value.etag.contains('\n')) return
        dev.androkern.installer.AtomicFile.writeText(f(key), value.etag + "\n" + value.body)
    }
}
