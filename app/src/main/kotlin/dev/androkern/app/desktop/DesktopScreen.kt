package dev.androkern.app.desktop

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.inputmethod.BaseInputConnection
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

/** A SurfaceView that takes keyboard focus and offers a key-event-only input connection, so the soft keyboard sends key events. */
private class DesktopSurfaceView(context: Context) : SurfaceView(context) {
    init { isFocusable = true; isFocusableInTouchMode = true }
    override fun onCheckIsTextEditor() = true
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return BaseInputConnection(this, false)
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
    val c = Ak.colors
    val view = LocalView.current
    val context = LocalContext.current
    var surfaceView by remember { mutableStateOf<SurfaceView?>(null) }

    // Immersive while the desktop is in front; bars come back when leaving.
    DisposableEffect(Unit) {
        val window = context.activity()?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler(onBack = onBack)
    // Rotation, insets, keyboard, mouse and window mode for the responsive engine (used by the inner window manager).
    DisposableEffect(surfaceView) {
        val stop = surfaceView?.let { DesktopEnvironment.attach(it) }
        onDispose { stop?.invoke() }
    }

    Box(Modifier.fillMaxSize().background(c.deep)) {
        // Created in every state so the surface is ready the moment the compositor starts; the host re-applies it then.
        AndroidView(
            modifier = Modifier.fillMaxSize().semantics { contentDescription = "Desktop" },
            factory = { ctx ->
                DesktopSurfaceView(ctx).also { sv ->
                    surfaceView = sv
                    sv.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) {}
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) {
                            val dm = sv.resources.displayMetrics
                            val hz = sv.display?.refreshRate ?: 60f
                            val dpi = Desktop.compositorDpi(sv.context)
                            Desktop.host.setSurface(SurfaceConfig(h.surface, w, hgt, dpi, hz))
                            Desktop.host.resize(w, hgt, dpi)
                        }
                        override fun surfaceDestroyed(h: SurfaceHolder) { Desktop.host.setSurface(null) }
                    })
                    sv.setOnTouchListener { v, e -> forwardTouch(e); if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick(); true }
                    sv.setOnKeyListener { _, code, e -> forwardKey(code, e) }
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
                    Text("The desktop did not start", color = c.red, style = MaterialTheme.typography.titleMedium)
                    Text(s.message, color = c.text, style = MaterialTheme.typography.bodyMedium)
                    AkButton("Try again", onRetry, Modifier.fillMaxWidthCompat())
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

private fun forwardTouch(e: MotionEvent) {
    val n = e.pointerCount
    val ops = TouchMap.ops(e.actionMasked, e.actionIndex, IntArray(n) { e.getPointerId(it) }, FloatArray(n) { e.getX(it) }, FloatArray(n) { e.getY(it) })
    for (o in ops) Desktop.host.touch(o.action, o.pointerId, o.x, o.y)
}

/** True when the key was handed to the desktop. System keys (back, volume, ...) stay with Android. */
private fun forwardKey(androidCode: Int, e: KeyEvent): Boolean {
    if (KeyMap.isSystemKey(androidCode)) return false
    val evdev = KeyMap.evdev(androidCode) ?: return false
    when (e.action) {
        KeyEvent.ACTION_DOWN -> Desktop.host.key(evdev, true, e.metaState)
        KeyEvent.ACTION_UP -> Desktop.host.key(evdev, false, e.metaState)
    }
    return true
}

/** The small pill at the top right; opens Stop desktop, Back to home and the keyboard toggle. */
@Composable
private fun DesktopMenu(stats: String, onStop: () -> Unit, onBack: () -> Unit, onKeyboard: () -> Unit) {
    val c = Ak.colors
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), contentAlignment = Alignment.TopEnd) {
        if (!open) {
            Text("⋯", color = c.text, fontSize = 22.sp, textAlign = TextAlign.Center,
                modifier = Modifier
                    .semantics { contentDescription = "Desktop menu" }
                    .background(c.surf.copy(alpha = .86f), androidx.compose.foundation.shape.CircleShape)
                    .androidClickable { open = true }
                    .padding(horizontal = 18.dp, vertical = 10.dp))
        } else {
            AkCard(Modifier.widthIn(max = 280.dp)) {
                Text("Desktop", color = c.text, style = MaterialTheme.typography.titleSmall)
                if (stats.isNotBlank()) Text(stats, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp)
                AkButton("Show keyboard", { onKeyboard(); open = false }, Modifier.fillMaxWidthCompat(), BtnKind.Tonal)
                AkButton("Back to home", { open = false; onBack() }, Modifier.fillMaxWidthCompat(), BtnKind.Tonal)
                AkButton("Stop desktop", { open = false; onStop() }, Modifier.fillMaxWidthCompat(), BtnKind.Danger)
                AkButton("Close menu", { open = false }, Modifier.fillMaxWidthCompat(), BtnKind.Outline)
            }
        }
    }
}

private fun Modifier.androidClickable(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick))

/**
 * The compositor is told 160 dpi (scale 1) so the hosted labwc gets the full physical resolution; the desktop scale is
 * applied inside labwc instead (ANDROKERN_SCALE, see [guestScale]). That keeps text sharp.
 */
const val COMPOSITOR_DPI = 160

/** Device density as a desktop scale, snapped to quarter steps and kept within 1x..3x. */
fun guestScale(densityDpi: Int): Double = (Math.round(densityDpi / 160.0 * 4) / 4.0).coerceIn(1.0, 3.0)
