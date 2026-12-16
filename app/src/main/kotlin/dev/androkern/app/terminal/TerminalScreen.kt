package dev.androkern.app.terminal

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import android.content.res.Configuration
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView

/**
 * One terminal: the Termux view plus the extra-keys row. The column is inset by the status bar and by the soft keyboard,
 * so when the keyboard opens the view gets smaller, TerminalView.updateSize runs, and the PTY is resized (TIOCSWINSZ):
 * programs such as vim and htop redraw to the visible area.
 */
@Composable
fun TerminalScreen(session: TerminalSession, client: AkSessionClient, typeface: Typeface, modifier: Modifier = Modifier, header: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    val density = ctx.resources.displayMetrics.density
    val mods = remember { Modifiers() }
    var modsVersion by remember { mutableIntStateOf(0) }
    var screenTick by remember { mutableIntStateOf(0) }
    client.onScreenChanged = { screenTick++ }
    mods.onChange = { modsVersion++ }
    var viewRef by remember { mutableStateOf<TerminalView?>(null) }
    // A hardware keyboard makes the view report "not a text editor" so Android hides its floating keyboard toggle;
    // the keyboard key in the extra-keys row overrides that when the on-screen keyboard is wanted anyway.
    val cfg = LocalConfiguration.current
    val hardwareKeyboard = cfg.keyboard != Configuration.KEYBOARD_NOKEYS && cfg.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES
    var softForced by remember { mutableStateOf(false) }
    LaunchedEffect(viewRef, hardwareKeyboard, softForced) {
        val v = viewRef ?: return@LaunchedEffect
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        v.setReportsTextEditor(softForced || !hardwareKeyboard)
        imm.restartInput(v)
        if (softForced) imm.showSoftInput(v, 0) else if (hardwareKeyboard) imm.hideSoftInputFromWindow(v.windowToken, 0)
    }
    LaunchedEffect(viewRef) {
        val v = viewRef ?: return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        // Workaround: until the IME has been shown once, the terminal view is not composited on the tablet (the
        // emulator has the text, onDraw runs, the screen stays black). One short show/hide cycle unblocks it.
        // Root cause not found yet; see docs/PHASE2-PROGRESS.md.
        softForced = true; kotlinx.coroutines.delay(400); softForced = false
        v.requestFocus() // the IME cycle moves focus away; hardware-keyboard input needs it back
    }
    val ak = dev.androkern.app.ui.Ak.colors
    val fgArgb = ak.text.toArgb(); val bgArgb = ak.term.toArgb()
    // Phones start smaller (about 11.5 dp, roughly 45 columns on a 360 dp screen); tablets keep 16 dp. Pinch still zooms.
    val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val startPx = ((if (widthDp < 600) 11.5f else 14 * 1.15f) * density).toInt()

    Column(modifier.fillMaxSize().background(ak.term).statusBarsPadding().imePadding().navigationBarsPadding()) {
        header()
        AndroidView(
            // Reading screenTick in the draw phase makes Compose redraw this node on every text change; the embedded
            // view's own invalidate() did not get its new content onto the screen.
            modifier = Modifier.weight(1f).fillMaxSize().drawWithContent { if (screenTick >= 0) drawContent() },
            factory = { c ->
                TerminalView(c, null).also { v ->
                    client.view = v
                    v.setTerminalViewClient(AkViewClient(c, mods, { v }, { px -> v.setTextSize(px) }, startPx))
                    // The renderer is created by setTextSize, so it must come before setTypeface.
                    v.setTextSize(startPx)
                    v.setTypeface(typeface)
                    v.attachSession(session)
                    v.isFocusable = true; v.isFocusableInTouchMode = true
                    v.requestFocus()
                    viewRef = v
                }
            },
            update = { v ->
                // Default foreground/background follow the palette (the emulator's colour table is public; no vendored code is touched).
                v.mEmulator?.mColors?.mCurrentColors?.let {
                    it[com.termux.terminal.TextStyle.COLOR_INDEX_FOREGROUND] = fgArgb
                    it[com.termux.terminal.TextStyle.COLOR_INDEX_BACKGROUND] = bgArgb
                }
                if (screenTick >= 0) { v.onScreenUpdated() }
            },
            onRelease = { client.view = null; client.onScreenChanged = null },
        )
        ExtraKeysRow(
            keys = ExtraKeys.default, mods = mods, modsVersion = modsVersion,
            onKey = { k -> if (k is ExtraKey.Action) { if (k.id == "keyboard") softForced = !softForced } else viewRef?.let { ExtraKeys.press(k, it, mods) } },
            onLongKey = { k -> ExtraKeys.lock(k, mods) },
        )
    }
}
