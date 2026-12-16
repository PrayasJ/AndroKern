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
import androidx.compose.foundation.verticalScroll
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
import dev.androkern.app.ui.LoaderPolicy
import kotlinx.coroutines.delay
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
    /** Embedded view-only preview (Look Studio): never takes focus or the soft keyboard. Set before the view is attached. */
    var preview = false
    init {
        isFocusable = true; isFocusableInTouchMode = true
        // No stylus-handwriting toolbar from the keyboard: this view is a key target, not a text field.
        if (android.os.Build.VERSION.SDK_INT >= 34) setAutoHandwritingEnabled(false)
        // Nothing here for autofill or content capture to read: a text-editor view that says so makes the system offer both.
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
    }
    override fun onCheckIsTextEditor() = !preview
    // The compositor draws the cursor itself (the guest's cursor image), so hide Android's pointer over the desktop; otherwise a
    // mouse or trackpad shows two cursors.
    private val hiddenPointer = android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)
    override fun onResolvePointerIcon(event: android.view.MotionEvent, pointerIndex: Int) = hiddenPointer
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!preview) post { if (!hasFocus()) requestFocus() }
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (preview) return
        // Keys (hardware, adb, IME) only reach the desktop while this view holds focus.
        if (hasWindowFocus && !hasFocus()) requestFocus()
        if (!hasWindowFocus) input?.releaseAll()
        clipboard?.onFocus(hasWindowFocus)
    }
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        // Enter is forwarded as a key (never an IME action), the keyboard has no extract/fullscreen UI.
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_ACCESSORY_ACTION
        if (android.os.Build.VERSION.SDK_INT >= 35) outAttrs.setStylusHandwritingEnabled(false)
        val i = input
        val f = field
        if (i == null || !f.active) {
            outAttrs.inputType = InputType.TYPE_NULL
            return KeyTextConnection(this, i)
        }
        outAttrs.inputType = ImeKind.inputType(f.purpose, f.hint)
        if (f.purpose == ImeKind.PURPOSE_PASSWORD || f.purpose == ImeKind.PURPOSE_PIN || f.hint and 0x80 != 0) {
            outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        outAttrs.initialSelStart = f.cursor
        outAttrs.initialSelEnd = f.anchor
        return DesktopInputConnection(this, i)
    }
}

/**
 * The connection while no desktop text field is active (TYPE_NULL): everything becomes key presses. Android's own
 * `BaseInputConnection` would hand words to the view as `ACTION_MULTIPLE` events, which the key path drops, so swipe typing,
 * suggestions and pasted-in text never arrived; here committed text is typed through [TextKeys] and deletes become
 * Backspace/Delete.
 */
private class KeyTextConnection(view: View, private val input: DesktopInput?) : BaseInputConnection(view, false) {
    private var composing = ""
    private fun send(events: List<Pair<Int, Boolean>>) { for ((k, down) in events) Desktop.host.key(k, down, 0) }
    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean { composing = ""; send(TextKeys.events(text)); return true }
    // A TYPE_NULL keyboard should not compose; if one does, the word is typed when it is committed or finished.
    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean { composing = text.toString(); return true }
    override fun setComposingRegion(start: Int, end: Int) = true
    override fun finishComposingText(): Boolean { val c = composing; composing = ""; send(TextKeys.events(c)); return true }
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (beforeLength < 0 || afterLength < 0) return false
        val drop = minOf(beforeLength, composing.length); composing = composing.dropLast(drop)
        send(TextKeys.deletes(beforeLength - drop, afterLength)); return true
    }
    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) = deleteSurroundingText(beforeLength, afterLength)
    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = ""
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""
    override fun getSelectedText(flags: Int): CharSequence? = null
    override fun getCursorCapsMode(reqModes: Int) = 0
    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = null
    override fun setSelection(start: Int, end: Int) = true
    override fun sendKeyEvent(event: KeyEvent): Boolean = input?.onKey(event) == true || super.sendKeyEvent(event)
    override fun performEditorAction(editorAction: Int): Boolean { send(listOf(TextKeys.KEY_ENTER to true, TextKeys.KEY_ENTER to false)); return true }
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
    override fun setComposingRegion(start: Int, end: Int) = s.setComposingRegion(start, end)
    override fun getCursorCapsMode(reqModes: Int) = 0
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): android.view.inputmethod.SurroundingText? {
        val before = s.textBeforeCursor(beforeLength); val sel = s.selectedText() ?: ""; val after = s.textAfterCursor(afterLength)
        return android.view.inputmethod.SurroundingText(before + sel + after, before.length, before.length + sel.length, -1)
    }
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

    private var imeSeen = false

    fun start() {
        Desktop.host.setImeListener { f -> handler.post { onField(f) } }
        // The user dismissing the keyboard must not leave the visibility model thinking it is still up (the next field
        // would never show it). Only a hide after the keyboard was seen visible counts: insets also arrive before it shows.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(sv) { v, insets ->
            val visible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (visible) imeSeen = true
            else if (imeSeen) { imeSeen = false; visibility.onDismissed() }
            androidx.core.view.ViewCompat.onApplyWindowInsets(v, insets)
        }
    }

    fun stop() {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(sv, null)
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
                // PULSE while connecting, CHASE once it is clearly a long wait (LoaderPolicy).
                var waitedMs by remember { mutableStateOf(0L) }
                LaunchedEffect(Unit) { delay(LoaderPolicy.DESKTOP_PULSE_MS); waitedMs = LoaderPolicy.DESKTOP_PULSE_MS }
                HexLoader(96.dp, LoaderPolicy.desktopStarting(waitedMs), description = "Starting the desktop")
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

/**
 * The desktop as a small, view-only surface inside another screen (the Look Studio preview). No keyboard, no focus, no touch
 * forwarding, no clipboard: the host composable puts its own gestures on top. The compositor is given this surface at the
 * device's scale times the surface's share of the screen width, so the preview shows the whole desktop in miniature, as the
 * full-screen view would lay it out. Leaving the composition detaches the surface; [DesktopScreen] attaches its own again.
 */
@Composable
fun DesktopPreviewSurface(modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier.semantics { contentDescription = "Live desktop preview" },
        factory = { ctx ->
            DesktopSurfaceView(ctx).also { sv ->
                sv.preview = true
                sv.isFocusable = false; sv.isFocusableInTouchMode = false
                sv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                sv.holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {}
                    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) {
                        val dm = sv.resources.displayMetrics
                        val hz = sv.display?.refreshRate ?: 60f
                        val dpi = (Desktop.compositorDpi(sv.context).toLong() * w / dm.widthPixels.coerceAtLeast(1)).toInt().coerceAtLeast(40)
                        Desktop.host.setSurface(SurfaceConfig(h.surface, w, hgt, dpi, hz))
                        Desktop.host.resize(w, hgt, dpi)
                    }
                    override fun surfaceDestroyed(h: SurfaceHolder) { Desktop.host.setSurface(null) }
                })
            }
        },
    )
}

private fun Modifier.fillMaxWidthCompat(): Modifier = this.then(Modifier.fillMaxWidth())

/**
 * A thin handle on the right edge: nearly invisible until used. Tap it for a compact sheet with the keyboard toggle,
 * Back to home and Stop desktop; tapping outside the sheet closes it.
 */
@Composable
internal fun DesktopMenu(stats: String, onStop: () -> Unit, onBack: () -> Unit, onKeyboard: () -> Unit) {
    val c = Ak.colors
    var open by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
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
            Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { open = false; help = false })
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).width(216.dp)
                    .background(c.surf.copy(alpha = .96f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .androidScroll().padding(vertical = 8.dp),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(if (help) "Touch gestures" else "Desktop", color = c.text, style = MaterialTheme.typography.titleSmall)
                    if (summary.isNotBlank()) Text(summary, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp)
                }
                if (help) {
                    for (r in GestureHelp.touch) Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(r.gesture, color = c.text, fontSize = 14.sp)
                        Text(r.action, color = c.muted, fontSize = 12.sp)
                    }
                    MenuRow("Back", c.text) { help = false }
                } else {
                    MenuRow("Keyboard", c.text) { onKeyboard(); open = false }
                    MenuRow("Gestures", c.text) { help = true }
                    MenuRow("Back to home", c.text) { open = false; onBack() }
                    MenuRow("Stop desktop", c.red) { open = false; onStop() }
                }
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

/** A sheet taller than a landscape phone scrolls instead of being cut off. */
@Composable
private fun Modifier.androidScroll(): Modifier = this.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))

private fun Modifier.androidClickable(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick))

/**
 * The compositor is told 160 dpi (scale 1) so the hosted labwc gets the full physical resolution; the desktop scale is
 * applied inside labwc instead (ANDROKERN_SCALE, see DesktopScale). That keeps text sharp.
 */
const val COMPOSITOR_DPI = 160
