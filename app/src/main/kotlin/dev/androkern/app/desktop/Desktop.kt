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
                "ANDROKERN_SIZE" to context.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds.let { "${it.width()}x${it.height()}" })))
    }

    /** Window manager of the current/next run (see [WmChoice]); set by [DesktopService.start]. */
    @Volatile var wm: WmChoice = WmChoice.NESTED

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
