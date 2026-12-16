package dev.androkern.app.setup.look

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import dev.androkern.app.desktop.Desktop
import dev.androkern.app.desktop.DesktopService
import dev.androkern.app.desktop.DesktopState
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.LookCatalog
import dev.androkern.installer.look.InstallState
import dev.androkern.installer.look.LookError
import dev.androkern.installer.look.LookErrorKind
import dev.androkern.installer.look.LookListener
import dev.androkern.installer.look.LookProgress
import dev.androkern.installer.look.LookStage
import dev.androkern.installer.look.LookStatus
import dev.androkern.installer.look.SelectResult
import dev.androkern.installer.look.SizeKind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** One [LookController] per data root for the whole process: its single worker is what keeps two look changes from overlapping. */
object LookControllers {
    private val map = ConcurrentHashMap<String, LookController>()
    fun get(context: Context, layout: Layout): LookController =
        map.getOrPut(layout.root.absolutePath) { LookController(context.applicationContext, layout, Desktop.host) }
}

/** Plugs the engine into the UI: call once at startup. Until then the Look Studio entry points stay hidden. */
object LookAdapter {
    fun register() {
        LookBackends.factory = { context, layout -> EngineLookBackend(context.applicationContext, layout, LookControllers.get(context, layout)) }
        LookBackends.decidedProbe = { layout -> runCatching { StateStore(layout).load().let { it.get("look.done") == "1" || it.get("look.skipped") == "1" } }.getOrDefault(true) }
    }
}

/**
 * [LookBackend] over [LookController] (docs/LOOK-STUDIO-SPEC.md section 4). Every changing call is queued on the controller's worker; progress,
 * results and cleanup come back to the studio model through [listener] (from the worker thread; the model's state is Compose state).
 *
 * A fetch is `engine.select(area, option)`: it installs what is missing, applies live, and cleans its download cache. The model then asks for
 * [applyArea] of the same option, which the engine treats as already applied. [cancelInstall] of the option that runs stops it at once; of a queued
 * one, it makes the queued call return as cancelled without touching the guest.
 */
class EngineLookBackend(
    private val context: Context, private val layout: Layout, private val ctl: LookController,
    /** Ask the guest for exact package sizes (an `apt-get -s` per option). Off: the catalog numbers (checked against Debian) are shown. */
    private val exactQuotes: Boolean = false,
) : LookBackend {
    override var listener: LookBackendListener? = null
    override val catalog: LookCatalog get() = ctl.engine.catalog

    @Volatile private var active: String? = null
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val quotes = mutableStateMapOf<String, Size>()
    private val quoteWork = Executors.newSingleThreadExecutor { r -> Thread(r, "look-quote").also { it.isDaemon = true } }
    private val asked = ConcurrentHashMap.newKeySet<String>()

    override fun freeMb(): Int = (layout.root.usableSpace / (1024 * 1024)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    override fun installedOptions(): Set<String> =
        ctl.engine.areas().flatMap { a -> a.options.filter { it.install != InstallState.NOT_INSTALLED }.map { LookAdapterModel.uiId(it.ref) } }.toSet()

    private fun configured(): Boolean = ctl.engine.status() !is LookStatus.NotConfigured

    override fun savedChoices(): Map<LookArea, String> {
        if (!configured()) return emptyMap()
        val sel = ctl.engine.selection()
        return sel.options.mapNotNull { (area, id) -> LookArea.bySpec(area)?.let { it to LookData.id(it, id) } }.toMap()
    }
    override fun savedAccent(): String? = if (configured()) ctl.engine.selection().accent?.uppercase() else null
    override fun savedTouch(): PanelSize? = if (configured()) runCatching { PanelSize.valueOf(ctl.engine.selection().touch) }.getOrNull() else null
    override fun savedTextSize(): Int? = if (configured()) ctl.engine.selection().fontSize else null
    override fun savedCursorSize(): Int? = if (configured()) ctl.engine.selection().cursorSize else null

    override fun quote(optionId: String): Size? {
        quotes[optionId]?.let { return it }
        if (!exactQuotes) return null
        val ref = LookAdapterModel.ref(optionId) ?: return null
        if (asked.add(optionId)) quoteWork.execute {
            if (ctl.busy) { asked.remove(optionId); return@execute }
            runCatching { LookAdapterModel.size(ctl.engine.quote(ref.area, ref.id, simulate = true)) }.onSuccess { quotes[optionId] = it }
        }
        return null
    }

    override fun decided(): Boolean = ctl.engine.status().let { it is LookStatus.Done || it is LookStatus.Skipped }

    // ---------- changes ----------

    override fun install(optionId: String) {
        val ref = LookAdapterModel.ref(optionId) ?: return
        cancelled.remove(optionId)
        var peak = 0L; var downloaded = 0L
        ctl.submit({ e, l ->
            if (cancelled.remove(optionId)) return@submit SelectResult(false, dev.androkern.installer.look.AppliedState.FAILED, error = LookError(LookErrorKind.CANCELLED, "Cancelled", true))
            active = optionId
            val wrapped = object : LookListener {
                private var lastStage: LookStage? = null
                override fun progress(p: LookProgress) {
                    l.progress(p)
                    if (p.stage == LookStage.DOWNLOADING) downloaded = maxOf(downloaded, p.bytesTotal.coerceAtLeast(p.bytesDone))
                    // Once the downloads are complete, measure what the fetch left on disk: that is what the cleanup will remove.
                    if (p.stage != lastStage && (p.stage == LookStage.INSTALLING || p.stage == LookStage.APPLYING)) peak = maxOf(peak, runCatching { e.leftoverBytes() }.getOrDefault(0L))
                    lastStage = p.stage
                    listener?.onInstallState(optionId, OptionInstall.Installing(LookAdapterModel.progress(p)))
                }
                override fun line(text: String) = l.line(text)
                override fun chrome(text: String) = l.chrome(text)
            }
            val r = try { e.select(ref.area, ref.id, wrapped) }
                catch (t: Throwable) { SelectResult(false, dev.androkern.installer.look.AppliedState.FAILED, message = t.message, error = LookError(LookErrorKind.OTHER, t.message ?: t.javaClass.simpleName, true)) }
                finally { active = null }
            if (r.ok) listener?.onCleaned(optionId, LookAdapterModel.cleanedMb(peak, runCatching { e.leftoverBytes() }.getOrDefault(0L), downloaded))
            r
        }, { r -> finishFetch(optionId, r) })
    }

    private fun finishFetch(optionId: String, r: SelectResult) {
        if (r.ok) { listener?.onInstallState(optionId, OptionInstall.Ready); report(r) }
        else listener?.onInstallState(optionId, OptionInstall.Failed(LookAdapterModel.error(r.error, r.message ?: "That did not work.")))
    }

    private fun report(r: SelectResult) { if (r.restartApps.isNotEmpty()) listener?.onRestartNeeded(r.restartApps) }

    override fun cancelInstall(optionId: String) {
        if (active == optionId) ctl.cancel() else cancelled.add(optionId)
    }

    override fun applyArea(area: LookArea, optionId: String) {
        val ref = LookAdapterModel.ref(optionId) ?: return
        ctl.select(ref.area, ref.id) { r -> if (r.ok) report(r) else listener?.onInstallState(optionId, OptionInstall.Failed(LookAdapterModel.error(r.error, r.message ?: "That did not work."))) }
    }

    override fun applyAccent(hex: String) = ctl.setAccent(hex) { report(it) }
    override fun applyTouch(size: PanelSize) = ctl.setTouch(size.name) { report(it) }
    override fun applyTextSize(pt: Int) {
        val v = pt.takeIf { it != 11 }
        ctl.setSize(SizeKind.FONT, v) { report(it) }; ctl.setSize(SizeKind.MONO, v) { report(it) }
    }
    override fun applyCursorSize(px: Int) = ctl.setSize(SizeKind.CURSOR, px.takeIf { it != 32 }) { report(it) }
    override fun setSystemDark(dark: Boolean) = ctl.setSystemDark(dark)

    /**
     * "Restart apps": the engine can only change what apps read at start, so the running apps are closed by restarting the desktop session
     * (the banner says so). With no session running there is nothing to close: the next start has everything.
     */
    override fun restartApps() {
        if (Desktop.state.value !is DesktopState.Running) return
        Thread({
            DesktopService.stop(context)
            val end = System.currentTimeMillis() + 15_000
            while (Desktop.state.value !is DesktopState.Stopped && System.currentTimeMillis() < end) Thread.sleep(150)
            DesktopService.start(context, layout)
        }, "look-restart-apps").start()
    }

    override fun startPreview() { /* the host starts the desktop service; the engine applies the committed look at session start */ }

    override fun skip() = ctl.skip { }
    override fun commit(keepForLater: Set<String>) = ctl.commit(LookAdapterModel.refs(keepForLater)) { }

    /**
     * Demo scene off, and the committed chrome back on the compositor, in queue order after the pending commit/skip so the text is the final one.
     */
    override fun leavePreview() {
        ctl.endPreview()
        ctl.submit({ e, _ -> e.chromeThemeText() }, { text -> Desktop.host.setChromeTheme(text) })
    }
}
