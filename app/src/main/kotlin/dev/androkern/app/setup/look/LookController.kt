package dev.androkern.app.setup.look

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.app.desktop.DesktopHost
import dev.androkern.installer.Check
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import dev.androkern.installer.catalog.Catalog
import dev.androkern.installer.catalog.OptionRef
import dev.androkern.installer.exec.ProcessRunner
import dev.androkern.installer.look.CommitResult
import dev.androkern.installer.look.LookEngine
import dev.androkern.installer.look.LookListener
import dev.androkern.installer.look.LookProgress
import dev.androkern.installer.look.LookRunner
import dev.androkern.installer.look.Recovery
import dev.androkern.installer.look.SelectResult
import dev.androkern.installer.look.SizeKind
import dev.androkern.installer.look.lookCacheCheck
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Thin app-side wrapper of the Look Studio engine (docs/LOOK-STUDIO-SPEC.md section 4): builds [LookRunner] from the app's layout, state and the
 * add-on's package sets, runs every blocking call on ONE worker thread (so two changes never overlap), and exposes progress as Compose state.
 * The screens next to this file (`*Screen*.kt`, `*Ui*.kt`) call these functions; none of them touches the guest or the compositor itself.
 *
 * Window chrome: whenever the engine says the title bar theme changed ([LookListener.chrome]) it is forwarded to [host] (the compositor).
 * Recommended flow for the setup screen (see [beginPreview] / [endPreview]): start the compositor, attach the surface, send the theme,
 * enable the preview scene, and disable it BEFORE the real desktop session starts.
 */
class LookController(context: Context, private val layout: Layout, /** The compositor to send the window chrome theme to; may be set later (before [beginPreview]). */ var host: DesktopHost? = null) {
    private val app = context.applicationContext
    private val catalog = Catalog { app.assets.open("catalog/$it").bufferedReader().readText() }
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "look-studio").also { it.isDaemon = true } }

    /** The engine. All of its changing calls block: use [submit] (or the helpers below), never the UI thread. Cheap reads (`areas()`, `selection()`) are fine anywhere. */
    val engine: LookEngine by lazy { build() }

    /** Latest progress of the running operation (null when idle). Shown as `Downloading 3 of 7 'name'`, bytes, speed. */
    var progress: LookProgress? by mutableStateOf(null); private set
    var busy: Boolean by mutableStateOf(false); private set
    /** Last finished result, for the error line and the "needs restart" note. */
    var lastResult: SelectResult? by mutableStateOf(null); private set
    /** Bumped after every change so Compose re-reads [LookEngine.areas] and friends. */
    var revision: Int by mutableStateOf(0); private set

    private fun build(): LookEngine {
        val store = StateStore(layout)
        val user = store.load().get("account.user") ?: error("no account yet")
        val addon = catalog.guiXfce
        val shell = if (store.load().get("account.shell") == "zsh") catalog.zsh else catalog.bash
        // never released by a look removal: the base system, the shell, the add-on itself and the apps the user chose
        val protectedPkgs = { (catalog.debian.packages + shell.packages + addon.packages + chosenAppPackages(store)).toSet() }
        return LookRunner(layout, store, Journal(File(layout.state, "journal.log")), catalog.looks, user, File(app.applicationInfo.nativeLibraryDir), ProcessRunner(), protectedPkgs)
    }

    private fun chosenAppPackages(store: StateStore): List<String> {
        val ids = store.load().get("addon.${catalog.guiXfce.id}.apps")?.split(',') ?: listOf("firefox")
        return catalog.apps.filter { it.id in ids }.flatMap { it.packages }
    }

    private val listener = object : LookListener {
        override fun progress(p: LookProgress) { progress = p }
        override fun chrome(text: String) { host?.setChromeTheme(text) }
    }

    /** Runs [block] on the worker with the engine and a listener that updates [progress] and the compositor; then refreshes [revision]. */
    fun <T> submit(block: (LookEngine, LookListener) -> T, done: (T) -> Unit = {}) {
        busy = true
        worker.execute {
            val r = try { block(engine, listener) } finally { busy = false; progress = null; revision++ }
            if (r is SelectResult) lastResult = r
            done(r)
        }
    }

    // --- the calls the screens make (each returns immediately; the result arrives in [done]) ---
    fun select(area: String, option: String, done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.select(area, option, l) }, done)
    fun setAppearance(value: String, done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.setAppearance(value, l) }, done)
    fun setAccent(hex: String?, done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.setAccent(hex, l) }, done)
    fun setTouch(size: String, done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.setTouch(size, l) }, done)
    fun setSize(kind: SizeKind, value: Int?, done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.setSize(kind, value, l) }, done)
    fun setChrome(key: String, value: String?, done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.setChrome(key, value, l) }, done)
    fun setSystemDark(dark: Boolean) = submit({ e, l -> e.setSystemDark(dark, l) })
    fun resetToDefault(done: (SelectResult) -> Unit = {}) = submit({ e, l -> e.resetToDefault(l) }, done)
    fun commit(keepForLater: Set<OptionRef> = emptySet(), done: (CommitResult) -> Unit = {}) = submit({ e, l -> e.commit(keepForLater, l) }, done)
    fun revert(keepForLater: Set<OptionRef> = emptySet(), done: (CommitResult) -> Unit = {}) = submit({ e, l -> e.revert(keepForLater, l) }, done)
    fun skip(done: (CommitResult) -> Unit = {}) = submit({ e, l -> e.skip(l) }, done)
    fun remove(options: List<OptionRef>, done: () -> Unit = {}) = submit({ e, l -> e.remove(options, l) }, { done() })
    fun repair(done: () -> Unit = {}) = submit({ e, l -> e.repair(l) }, { done() })
    /** From any thread: stops the running operation at the next safe point (immediately while downloading). */
    fun cancel() = engine.cancel()

    /** At app start, off the UI thread: syncs the shipped data into the guest and finishes the cleanup of an operation a crash interrupted. */
    fun startup(done: (Recovery) -> Unit = {}) = submit({ e, _ -> e.syncData(); e.recover() }, done)

    /** Before the desktop add-on is removed: releases every look package and download (the home directory is never touched). */
    fun removeAllForAddonRemoval(done: () -> Unit = {}) = submit({ e, l -> e.remove(e.removable().map { it.ref } + e.previewedUnused().map { it.ref }, l) }, { done() })

    // --- compositor preview of the window chrome (docs/PHASE9-CHROME.md) ---

    /** Start of the setup screen's desktop view, once the compositor runs and the surface is attached: sends the theme, then shows the demo windows. */
    fun beginPreview(h: DesktopHost? = host) { val hh = h ?: return; host = hh; hh.setChromeTheme(engine.chromeThemeText()); hh.setChromePreview(true) }
    /** Before the real session starts (and when the screen goes away): demo windows off. The theme stays, so real windows already look right. */
    fun endPreview(h: DesktopHost? = host) { h?.setChromePreview(false) }
    /** Back to the compositor's built-in title bars (for example after leaving without a committed look). An empty text resets the theme. */
    fun resetChrome(h: DesktopHost? = host) { h?.setChromeTheme("") }
    /** What a desktop start sends: the committed look's chrome. Call before the first session when a look is committed. */
    fun sendCommittedChrome(h: DesktopHost? = host) { h?.setChromeTheme(engine.chromeThemeText()) }

    // --- other wiring ---
    /** Doctor check `look-cache` (leftovers of look downloads); the fix is `engine.cleanLeftovers()`. */
    fun doctorChecks(): List<Check> = listOf(lookCacheCheck(engine))
    /** Environment for `DesktopSession.command` so the first start of an `auto` look already has the right colours. */
    fun sessionEnv(): Map<String, String> = engine.sessionEnv()
}
