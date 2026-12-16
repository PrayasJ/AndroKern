package dev.androkern.app.setup

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import dev.androkern.app.ui.Ak
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore
import java.io.File

/** Whether to offer the Powerlevel10k wizard now: once per install, only for zsh, and not when a prompt config already exists. */
fun shouldOfferP10k(layout: Layout, user: String, shell: String): Boolean = runCatching {
    SetupModel.shouldOfferP10k(shell, StateStore.forApp(layout).load().bool(SetupModel.P10K_OFFERED_KEY), File(layout.home, "$user/.p10k.zsh").exists())
}.getOrDefault(false)

/** Remembers that the offer was shown, so "Not now" is final (the wizard stays available as `p10k configure`). */
fun markP10kOffered(layout: Layout) {
    runCatching { StateStore.forApp(layout).update { it.with(SetupModel.P10K_OFFERED_KEY, "true") } }
}

/**
 * One-time offer after the first terminal opens (design: TabletP10k). Accepting types `p10k configure` into the terminal;
 * the wizard itself runs there, and it backs up `.zshrc` before it changes anything.
 */
@Composable
fun P10kOfferDialog(onRun: () -> Unit, onSkip: () -> Unit) {
    val c = Ak.colors
    AlertDialog(
        onDismissRequest = onSkip, containerColor = c.surf, titleContentColor = c.text, textContentColor = c.muted,
        title = { Text("Set up your prompt?") },
        text = { Text("Powerlevel10k can walk you through choosing a prompt style in the terminal. Your .zshrc is backed up before any change, and you can run the wizard again any time with p10k configure.") },
        confirmButton = { TextButton(onRun) { Text("Run the wizard", color = c.acc) } },
        dismissButton = { TextButton(onSkip) { Text("Not now", color = c.muted) } },
    )
}
