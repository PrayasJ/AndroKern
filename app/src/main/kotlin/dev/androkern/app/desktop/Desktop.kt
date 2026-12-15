package dev.androkern.app.desktop

import dev.androkern.installer.Layout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Process-wide holder: the service owns the lifetime, the UI reads state and talks to the host. */
object Desktop {
    val host = DesktopHost()
    val runner = DesktopRunner(host)
    val state: StateFlow<DesktopState> get() = runner.state

    /** Latest compositor statistics line (empty when not running). */
    val stats = MutableStateFlow("")

    /** Set by [DesktopService.start] before the service runs. */
    @Volatile var layout: Layout? = null

    /** Builds the guest session: the installer's `DesktopSession` command run through proot. */
    @Volatile var guestFactory: GuestDesktopFactory = { context, layout, user ->
        if (!dev.androkern.installer.guest.DesktopSession.isInstalled(layout))
            throw IllegalStateException("The desktop add-on is not installed (or needs a repair).")
        CommandGuestDesktop(dev.androkern.installer.guest.DesktopSession.command(
            dev.androkern.installer.guest.ProotConfig(java.io.File(context.applicationInfo.nativeLibraryDir), layout), user,
            mapOf("ANDROKERN_SCALE" to dev.androkern.app.setup.DesktopScale.env(dev.androkern.app.setup.DesktopScale.resolve(
                    dev.androkern.app.setup.DesktopSettings(layout).scale, context.resources.displayMetrics.densityDpi)),
                "ANDROKERN_SIZE" to context.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds.let { "${it.width()}x${it.height()}" })))
    }

    /** True when the compositor library with the desktop API is in this build. */
    val available: Boolean get() = host.available
}
