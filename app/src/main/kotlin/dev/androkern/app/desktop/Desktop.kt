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

    /** Replaced at merge time by the adapter over the installer's desktop session. */
    @Volatile var guestFactory: GuestDesktopFactory = NotWiredGuestDesktop.factory

    /** True when the compositor library with the desktop API is in this build. */
    val available: Boolean get() = host.available
}
