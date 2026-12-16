package dev.androkern.app.desktop

import dev.androkern.installer.Layout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Process-wide holder: the service owns the lifetime, the UI reads state and talks to the host. */
object Desktop {
    val host = DesktopHost()
    val runner = DesktopRunner(host,
        beforeStart = { layout?.let { CrashRecovery.beforeStart(it) } },
        afterStop = { layout?.let { CrashRecovery.afterStop(it) } },
        policy = dev.androkern.installer.safety.RestartPolicy())
    val state: StateFlow<DesktopState> get() = runner.state

    /** Latest compositor statistics line (empty when not running). */
    val stats = MutableStateFlow("")

    /** Set by [DesktopService.start] before the service runs. */
    @Volatile var layout: Layout? = null

    /** Builds the guest session: the installer's `DesktopSession` command run through proot. */
    @Volatile var guestFactory: GuestDesktopFactory = { context, layout, user ->
        if (!dev.androkern.installer.guest.DesktopSession.isInstalled(layout))
            throw IllegalStateException("The desktop add-on is not installed (or needs a repair).")
        CommandGuestDesktop(registry = dev.androkern.installer.safety.ProcessRegistry(layout), cmd = dev.androkern.installer.guest.DesktopSession.command(
            dev.androkern.app.files.FilesAccess.prootConfig(context, layout, user), user,
            mapOf("ANDROKERN_SCALE" to dev.androkern.app.setup.DesktopScale.env(dev.androkern.app.setup.DesktopScale.resolve(
                    dev.androkern.app.setup.DesktopSettings(layout).scale, context.resources.displayMetrics.densityDpi)),
                "ANDROKERN_WM" to wm.key,
                "ANDROKERN_SIZE" to context.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds.let { "${it.width()}x${it.height()}" }) + lookEnv(context, layout)))
    }

    /**
     * Look Studio: the engine's session environment (`ANDROKERN_SCHEME` when appearance is `auto`, so the first frame already has the right colours).
     * `auto` follows the app's own light or dark, so the engine is told what that is right now. Never fails a start: no look, no variables.
     */
    private fun lookEnv(context: android.content.Context, layout: Layout): Map<String, String> = runCatching {
        val engine = dev.androkern.app.setup.look.LookControllers.get(context, layout).engine
        if (engine.selection().options["appearance"] == "auto") {
            val system = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            engine.setSystemDark(dev.androkern.app.ui.ThemeController(layout).setting.isDark(system))
        }
        engine.sessionEnv()
    }.getOrDefault(emptyMap())

    /** Window manager of the current/next run (see [WmChoice]); set by [DesktopService.start]. */
    @Volatile var wm: WmChoice = WmChoice.INNER

    /**
     * The density the compositor is told. Nested labwc gets 160 dpi (scale 1, labwc scales itself); the inner window
     * manager gets the real scale (Settings override, else device density) because it renders windows itself.
     */
    fun compositorDpi(context: android.content.Context): Int {
        if (wm != WmChoice.INNER) return COMPOSITOR_DPI
        val layout = layout ?: return context.resources.displayMetrics.densityDpi
        val scale = dev.androkern.app.setup.DesktopScale.resolve(dev.androkern.app.setup.DesktopSettings(layout).scale, context.resources.displayMetrics.densityDpi)
        return Math.round(scale * 160).toInt()
    }

    /** True when the compositor library with the desktop API is in this build. */
    val available: Boolean get() = host.available
}
