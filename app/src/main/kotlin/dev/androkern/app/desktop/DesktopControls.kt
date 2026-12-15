package dev.androkern.app.desktop

/** What the home screen needs to show and drive the desktop. */
data class DesktopControls(
    val state: DesktopState = DesktopState.Stopped,
    /** The compositor library with the desktop API is in this build. */
    val available: Boolean = false,
    val onOpen: () -> Unit = {},
    val onStop: () -> Unit = {},
) {
    val active: Boolean get() = state is DesktopState.Starting || state is DesktopState.Running
}
