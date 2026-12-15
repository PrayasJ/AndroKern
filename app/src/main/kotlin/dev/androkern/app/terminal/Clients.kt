package dev.androkern.app.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * CTRL / ALT / SHIFT toggled from the extra-keys row. One-shot: a modifier applies to the next key and then clears,
 * unless [locked] (long-press). Read by the terminal view for both soft and hardware keyboard input.
 */
class Modifiers {
    @Volatile var ctrl = false
    @Volatile var alt = false
    @Volatile var shift = false
    @Volatile var ctrlLocked = false
    @Volatile var altLocked = false
    var onChange: (() -> Unit)? = null

    /** Called after a key has been sent: drops the one-shot modifiers. */
    fun consume() {
        var changed = false
        if (ctrl && !ctrlLocked) { ctrl = false; changed = true }
        if (alt && !altLocked) { alt = false; changed = true }
        if (shift) { shift = false; changed = true }
        if (changed) onChange?.invoke()
    }
}

/** Session side: text changes repaint the view, copy/paste use the Android clipboard (only on an explicit user action). */
class AkSessionClient(
    private val context: Context,
    private val onFinished: (TerminalSession) -> Unit = {},
) : TerminalSessionClient {
    @Volatile var view: TerminalView? = null
    /** Compose bumps a state from here so the AndroidView host repaints (plain View.invalidate did not reach the screen). */
    @Volatile var onScreenChanged: (() -> Unit)? = null

    override fun onTextChanged(changedSession: TerminalSession) {
        view?.onScreenUpdated(); onScreenChanged?.invoke()
    }
    override fun onTitleChanged(changedSession: TerminalSession) {}
    override fun onSessionFinished(finishedSession: TerminalSession) { onFinished(finishedSession) }
    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("terminal", text))
    }
    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!text.isNullOrEmpty()) session?.emulator?.paste(text)
    }
    override fun onBell(session: TerminalSession) {}
    override fun onColorsChanged(session: TerminalSession) { view?.onScreenUpdated(); onScreenChanged?.invoke() }
    override fun onTerminalCursorStateChange(state: Boolean) {}
    override fun getTerminalCursorStyle(): Int = TerminalSessions.defaultCursorStyle
    override fun logError(tag: String, message: String) { Log.e(tag, message) }
    override fun logWarn(tag: String, message: String) { Log.w(tag, message) }
    override fun logInfo(tag: String, message: String) { Log.i(tag, message) }
    override fun logDebug(tag: String, message: String) { Log.d(tag, message) }
    override fun logVerbose(tag: String, message: String) { Log.v(tag, message) }
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) { Log.e(tag, message, e) }
    override fun logStackTrace(tag: String, e: Exception) { Log.e(tag, "error", e) }
}

/** View side: taps open the keyboard, pinch changes the font size, modifiers come from [Modifiers]. */
class AkViewClient(
    private val context: Context,
    private val mods: Modifiers,
    private val view: () -> TerminalView?,
    private val onTextSize: (Int) -> Unit,
    private var textSizePx: Int,
) : TerminalViewClient {
    private var scaleAcc = 1f

    override fun onScale(scale: Float): Float {
        scaleAcc *= scale
        if (scaleAcc > 1.12f || scaleAcc < 0.89f) {
            val step = if (scaleAcc > 1f) 2 else -2
            textSizePx = (textSizePx + step).coerceIn(MIN_PX, MAX_PX)
            onTextSize(textSizePx)
            scaleAcc = 1f
        }
        return scaleAcc
    }

    override fun onSingleTapUp(e: MotionEvent) {
        val v = view() ?: return
        v.requestFocus()
        // With a hardware keyboard attached the view says it is not a text editor: do not summon the soft keyboard.
        if (!v.onCheckIsTextEditor()) return
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = true
    override fun copyModeChanged(copyMode: Boolean) {}
    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false
    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
    override fun onLongPress(event: MotionEvent): Boolean = false
    override fun readControlKey() = mods.ctrl
    override fun readAltKey() = mods.alt
    override fun readShiftKey() = mods.shift
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean { mods.consume(); return false }
    override fun onEmulatorSet() {}
    override fun logError(tag: String, message: String) { Log.e(tag, message) }
    override fun logWarn(tag: String, message: String) { Log.w(tag, message) }
    override fun logInfo(tag: String, message: String) { Log.i(tag, message) }
    override fun logDebug(tag: String, message: String) { Log.d(tag, message) }
    override fun logVerbose(tag: String, message: String) { Log.v(tag, message) }
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) { Log.e(tag, message, e) }
    override fun logStackTrace(tag: String, e: Exception) { Log.e(tag, "error", e) }

    companion object { const val MIN_PX = 16; const val MAX_PX = 96 }
}
