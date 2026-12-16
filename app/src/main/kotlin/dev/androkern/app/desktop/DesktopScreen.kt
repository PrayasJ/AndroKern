package dev.androkern.app.desktop

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ViewTreeObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexLoader
import dev.androkern.app.ui.MonoFamily

/**
 * A SurfaceView that takes keyboard focus. With no text field focused in the desktop it offers a key-event-only input
 * connection (the soft keyboard sends key events); while a Wayland client has a text field enabled it offers a full
 * text connection backed by [DesktopInput.ime], with the input type that field asked for.
 */
private class DesktopSurfaceView(context: Context) : SurfaceView(context) {
    var input: DesktopInput? = null
    var field = ImeField()
    /** Clipboard bridge: reads Android's clipboard only when this window gains focus. */
    var clipboard: ClipboardBridge? = null
    init {
        isFocusable = true; isFocusableInTouchMode = true
        // No stylus-handwriting toolbar from the keyboard: this view is a key target, not a text field.
        if (android.os.Build.VERSION.SDK_INT >= 34) setAutoHandwritingEnabled(false)
    }
    override fun onCheckIsTextEditor() = true
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { if (!hasFocus()) requestFocus() }
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // Keys (hardware, adb, IME) only reach the desktop while this view holds focus.
        if (hasWindowFocus && !hasFocus()) requestFocus()
        if (!hasWindowFocus) input?.releaseAll()
        clipboard?.onFocus(hasWindowFocus)
    }
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        if (android.os.Build.VERSION.SDK_INT >= 33) outAttrs.setStylusHandwritingEnabled(false)
        val i = input
        val f = field
        if (i == null || !f.active) {
            outAttrs.inputType = InputType.TYPE_NULL
            return BaseInputConnection(this, false)
        }
        outAttrs.inputType = ImeKind.inputType(f.purpose, f.hint)
        outAttrs.initialSelStart = f.cursor
        outAttrs.initialSelEnd = f.anchor
        return DesktopInputConnection(this, i)
    }
}

/** The Android InputConnection of a focused desktop text field: every call goes to the pure [ImeSession]. */
private class DesktopInputConnection(view: View, private val input: DesktopInput) : BaseInputConnection(view, false) {
    private val s = input.ime
    override fun beginBatchEdit() = s.beginBatch()
    override fun endBatchEdit() = s.endBatch()
    override fun commitText(text: CharSequence, newCursorPosition: Int) = s.commitText(text, newCursorPosition)
    override fun setComposingText(text: CharSequence, newCursorPosition: Int) = s.setComposingText(text, newCursorPosition)
    override fun finishComposingText() = s.finishComposingText()
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = s.deleteSurroundingText(beforeLength, afterLength)
    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) = s.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
    override fun setSelection(start: Int, end: Int) = s.setSelection(start, end)
    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = s.textBeforeCursor(n)
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = s.textAfterCursor(n)
    override fun getSelectedText(flags: Int): CharSequence? = s.selectedText()
    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = null
    override fun requestCursorUpdates(cursorUpdateMode: Int) = true
    override fun sendKeyEvent(event: KeyEvent): Boolean = input.onKey(event)
    override fun performEditorAction(editorAction: Int): Boolean {
        Desktop.host.key(KEY_ENTER, true, 0); Desktop.host.key(KEY_ENTER, false, 0)
        return true
    }
    private companion object { const val KEY_ENTER = 28 }
}

/**
 * Follows the focused text field of the desktop: keeps the view's field and the session in step, restarts the soft
 * keyboard when the kind of field changes, shows it when a field becomes active and hides it a moment after the last one
 * goes away, and tells it where the cursor is.
 */
private class ImeController(private val sv: DesktopSurfaceView, private val input: DesktopInput) {
    private val handler = Handler(Looper.getMainLooper())
    private val visibility = ImeVisibility()
    private val imm = sv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val hide = Runnable { onTimer() }

    fun start() = Desktop.host.setImeListener { f -> handler.post { onField(f) } }

    fun stop() {
        Desktop.host.setImeListener(null)
        handler.removeCallbacksAndMessages(null)
    }

    private fun onField(f: ImeField) {
        val prev = sv.field
        sv.field = f
        input.ime.onField(f)
        if (prev.kind != f.kind) imm.restartInput(sv)
        act(visibility.onActive(f.active, SystemClock.uptimeMillis()))
        if (f.active) cursor(f)
        handler.removeCallbacks(hide)
        visibility.deadline()?.let { handler.postAtTime(hide, it) }
    }

    private fun onTimer() = act(visibility.onTimer(SystemClock.uptimeMillis()))

    private fun act(a: ImeVisibility.Action) {
        when (a) {
            ImeVisibility.Action.Show -> imm.showSoftInput(sv, 0)
            ImeVisibility.Action.Hide -> imm.hideSoftInputFromWindow(sv.windowToken, 0)
            ImeVisibility.Action.None -> {}
        }
    }

    private fun cursor(f: ImeField) {
        try {
            val b = CursorAnchorInfo.Builder()
                .setSelectionRange(f.anchor, f.cursor)
                .setInsertionMarkerLocation(f.x.toFloat(), f.y.toFloat(), (f.y + f.h).toFloat(), (f.y + f.h).toFloat(), CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION)
            imm.updateCursorAnchorInfo(sv, b.build())
        } catch (_: RuntimeException) {}
    }
}

private fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/**
 * The desktop in front: the compositor's surface fills the screen, system bars hidden. Back goes home without stopping it
 * (the notification and the menu stop it). [onBack] returns to the home screen, [onStop] stops the desktop.
 */
@Composable
fun DesktopScreen(onBack: () -> Unit, onStop: () -> Unit, onRetry: () -> Unit) {
    val state by Desktop.state.collectAsState()
    val stats by Desktop.stats.collectAsState()
    // Stopped is also the state for a moment before the service reports Starting, so "starting up" is right only until the
    // desktop has been seen active; Stopped after that means it was stopped (menu, notification): go back to Home instead of
    // sitting on the loader forever.
    var seenActive by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state is DesktopState.Starting || state is DesktopState.Running) seenActive = true
        else if (state is DesktopState.Stopped && seenActive) onBack()
    }
    val c = Ak.colors
    val view = LocalView.current
    val context = LocalContext.current
    var surfaceView by remember { mutableStateOf<SurfaceView?>(null) }
    var imeController by remember { mutableStateOf<Any?>(null) }

    // Immersive while the desktop is in front; bars come back when leaving.
    DisposableEffect(Unit) {
        val window = context.activity()?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(Unit) {
        onDispose {
            (imeController as? ImeController)?.stop()
            (surfaceView as? DesktopSurfaceView)?.clipboard?.stop()
            Desktop.host.setClipboardListener(null)
            ((surfaceView as? DesktopSurfaceView)?.input)?.releaseAll()
        }
    }
    BackHandler(onBack = onBack)
    // Rotation, insets, keyboard, mouse and window mode for the responsive engine (used by the inner window manager).
    DisposableEffect(surfaceView) {
        val stop = surfaceView?.let { DesktopEnvironment.attach(it) }
        onDispose { stop?.invoke() }
    }

    // The display's rounded corners hide the corners of a full-screen surface (panels sit there), so the surface keeps a margin.
    val hostView = androidx.compose.ui.platform.LocalView.current
    var cornerPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    DisposableEffect(hostView) {
        val l = ViewTreeObserver.OnGlobalLayoutListener {
            val pad = DesktopEnvironment.cornerPad(DesktopEnvironment.maxCornerRadius(hostView))
            if (pad != cornerPx) { cornerPx = pad; DesktopEnvironment.cornerPadPx = pad }
        }
        hostView.viewTreeObserver.addOnGlobalLayoutListener(l)
        l.onGlobalLayout()
        onDispose { if (hostView.viewTreeObserver.isAlive) hostView.viewTreeObserver.removeOnGlobalLayoutListener(l); DesktopEnvironment.cornerPadPx = 0 }
    }
    val cornerDp = with(androidx.compose.ui.platform.LocalDensity.current) { cornerPx.toDp() }

    Box(Modifier.fillMaxSize().background(c.deep)) {
        // Created in every state so the surface is ready the moment the compositor starts; the host re-applies it then.
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(cornerDp).semantics { contentDescription = "Desktop" },
            factory = { ctx ->
                DesktopSurfaceView(ctx).also { sv ->
                    surfaceView = sv
                    val input = DesktopInput(Desktop.host, sv, ctx.resources.displayMetrics.densityDpi)
                    sv.input = input
                    imeController = ImeController(sv, input).also { it.start() }
                    val clip = ClipboardBridge(AndroidClipboardPort(ctx), ClipboardSink { Desktop.host.clipboardSet(it) })
                    sv.clipboard = clip
                    Desktop.host.setClipboardListener { text, sensitive -> clip.onGuestText(text, sensitive) }
                    sv.post { if (sv.hasWindowFocus()) clip.onFocus(true) }
                    sv.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) {}
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) {
                            val dm = sv.resources.displayMetrics
                            val hz = sv.display?.refreshRate ?: 60f
                            val dpi = Desktop.compositorDpi(sv.context)
                            input.setScreen(w, hgt)
                            Desktop.host.setSurface(SurfaceConfig(h.surface, w, hgt, dpi, hz))
                            Desktop.host.resize(w, hgt, dpi)
                        }
                        override fun surfaceDestroyed(h: SurfaceHolder) { Desktop.host.setSurface(null) }
                    })
                    sv.setOnTouchListener { v, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN && !v.hasFocus()) v.requestFocus(); input.onTouch(e) }
                    sv.setOnGenericMotionListener { _, e -> input.onGenericMotion(e) }
                    sv.setOnKeyListener { _, _, e -> input.onKey(e) }
                    sv.requestFocus()
                }
            },
        )
        when (val s = state) {
            DesktopState.Starting, DesktopState.Stopped -> Column(Modifier.fillMaxSize().background(c.bg), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                HexLoader(96.dp)
                Text("Starting the desktop…", color = c.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 18.dp))
                Text("This can take a few seconds the first time.", color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
            is DesktopState.Failed -> Box(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                AkCard(Modifier.widthIn(max = 520.dp), tint = c.redTint) {
                    Text(if (s.crashed) "The desktop stopped" else "The desktop did not start", color = c.red, style = MaterialTheme.typography.titleMedium)
                    Text(s.message, color = c.text, style = MaterialTheme.typography.bodyMedium)
                    AkButton(if (s.crashed) "Restart the desktop" else "Try again", onRetry, Modifier.fillMaxWidthCompat())
                    AkButton("Back to home", { onStop(); onBack() }, Modifier.fillMaxWidthCompat(), BtnKind.Tonal)
                }
            }
            DesktopState.Running -> DesktopMenu(stats, onStop, onBack, onKeyboard = {
                surfaceView?.let { sv ->
                    sv.requestFocus()
                    (sv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
                }
            })
        }
    }
}

private fun Modifier.fillMaxWidthCompat(): Modifier = this.then(Modifier.fillMaxWidth())

/**
 * A thin handle on the right edge: nearly invisible until used. Tap it for a compact sheet with the keyboard toggle,
 * Back to home and Stop desktop; tapping outside the sheet closes it.
 */
@Composable
private fun DesktopMenu(stats: String, onStop: () -> Unit, onBack: () -> Unit, onKeyboard: () -> Unit) {
    val c = Ak.colors
    var open by remember { mutableStateOf(false) }
    val summary = StatsSummary.summary(stats)
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (!open) {
            // 28 dp touch target, 4 dp visible bar.
            Box(
                Modifier.align(Alignment.CenterEnd).width(28.dp).height(88.dp)
                    .semantics { contentDescription = "Desktop menu" }
                    .androidClickable { open = true },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.padding(end = 3.dp).width(4.dp).height(44.dp)
                    .background(c.text.copy(alpha = .28f), androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
            }
        } else {
            Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { open = false })
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).width(216.dp)
                    .background(c.surf.copy(alpha = .96f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .padding(vertical = 8.dp),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Desktop", color = c.text, style = MaterialTheme.typography.titleSmall)
                    if (summary.isNotBlank()) Text(summary, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp)
                }
                MenuRow("Keyboard", c.text) { onKeyboard(); open = false }
                MenuRow("Back to home", c.text) { open = false; onBack() }
                MenuRow("Stop desktop", c.red) { open = false; onStop() }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(label, color = color, fontSize = 15.sp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).androidClickable(onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp))
}

private fun Modifier.androidClickable(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick))

/**
 * The compositor is told 160 dpi (scale 1) so the hosted labwc gets the full physical resolution; the desktop scale is
 * applied inside labwc instead (ANDROKERN_SCALE, see DesktopScale). That keeps text sharp.
 */
const val COMPOSITOR_DPI = 160
