package dev.androkern.app.terminal

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.terminal.KeyHandler
import com.termux.view.TerminalView

/** A key in the row: a label, what it does, and an accessibility description. */
sealed interface ExtraKey {
    val label: String
    val description: String

    data class Code(override val label: String, val keyCode: Int, override val description: String) : ExtraKey
    data class Text(override val label: String, val text: String, override val description: String = label) : ExtraKey
    data class Mod(override val label: String, val which: Which, override val description: String) : ExtraKey
    enum class Which { CTRL, ALT }
    /** Not a key: a host action (the on-screen keyboard toggle). */
    data class Action(override val label: String, val id: String, override val description: String) : ExtraKey
}

object ExtraKeys {
    /** Default row: what a phone keyboard lacks. Customization (the editor in the designs) comes with the settings screen. */
    val default: List<ExtraKey> = listOf(
        ExtraKey.Code("ESC", KeyEvent.KEYCODE_ESCAPE, "Escape"),
        ExtraKey.Code("TAB", KeyEvent.KEYCODE_TAB, "Tab"),
        ExtraKey.Mod("CTRL", ExtraKey.Which.CTRL, "Control"),
        ExtraKey.Mod("ALT", ExtraKey.Which.ALT, "Alt"),
        ExtraKey.Code("←", KeyEvent.KEYCODE_DPAD_LEFT, "Left arrow"),
        ExtraKey.Code("↓", KeyEvent.KEYCODE_DPAD_DOWN, "Down arrow"),
        ExtraKey.Code("↑", KeyEvent.KEYCODE_DPAD_UP, "Up arrow"),
        ExtraKey.Code("→", KeyEvent.KEYCODE_DPAD_RIGHT, "Right arrow"),
        ExtraKey.Text("|", "|", "Pipe"),
        ExtraKey.Text("~", "~", "Tilde"),
        ExtraKey.Text("/", "/", "Slash"),
        ExtraKey.Text("-", "-", "Dash"),
        ExtraKey.Code("HOME", KeyEvent.KEYCODE_MOVE_HOME, "Home"),
        ExtraKey.Code("END", KeyEvent.KEYCODE_MOVE_END, "End"),
        ExtraKey.Code("PGUP", KeyEvent.KEYCODE_PAGE_UP, "Page up"),
        ExtraKey.Code("PGDN", KeyEvent.KEYCODE_PAGE_DOWN, "Page down"),
        ExtraKey.Action("⌨", "keyboard", "Show or hide the on-screen keyboard"),
    )

    /** Sends [key] to the terminal, applying (and then clearing) the one-shot modifiers. */
    fun press(key: ExtraKey, view: TerminalView, mods: Modifiers) {
        when (key) {
            is ExtraKey.Mod -> when (key.which) {
                ExtraKey.Which.CTRL -> { mods.ctrl = !mods.ctrl; mods.ctrlLocked = false }
                ExtraKey.Which.ALT -> { mods.alt = !mods.alt; mods.altLocked = false }
            }.also { mods.onChange?.invoke() }
            is ExtraKey.Action -> {} // handled by the screen
            is ExtraKey.Code -> {
                var mod = 0
                if (mods.ctrl) mod = mod or KeyHandler.KEYMOD_CTRL
                if (mods.alt) mod = mod or KeyHandler.KEYMOD_ALT
                if (mods.shift) mod = mod or KeyHandler.KEYMOD_SHIFT
                view.handleKeyCode(key.keyCode, mod)
                mods.consume()
            }
            is ExtraKey.Text -> {
                for (cp in key.text.codePoints().toArray()) view.inputCodePoint(cp, mods.ctrl, mods.alt)
                mods.consume()
            }
        }
    }

    /** Long-press on CTRL or ALT locks it until tapped again. */
    fun lock(key: ExtraKey, mods: Modifiers) {
        if (key !is ExtraKey.Mod) return
        when (key.which) {
            ExtraKey.Which.CTRL -> { mods.ctrl = true; mods.ctrlLocked = true }
            ExtraKey.Which.ALT -> { mods.alt = true; mods.altLocked = true }
        }
        mods.onChange?.invoke()
    }
}

/** Scrollable row of 48dp-high keys (touch target size). CTRL and ALT show their state to screen readers too. */
@Composable
fun ExtraKeysRow(
    keys: List<ExtraKey>,
    mods: Modifiers,
    modsVersion: Int,
    onKey: (ExtraKey) -> Unit,
    onLongKey: (ExtraKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = dev.androkern.app.ui.Ak.colors
    Surface(modifier.fillMaxWidth(), color = c.deep) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (k in keys) {
                val on = modsVersion >= 0 && when (k) {
                    is ExtraKey.Mod -> if (k.which == ExtraKey.Which.CTRL) mods.ctrl else mods.alt
                    else -> false
                }
                val locked = k is ExtraKey.Mod && (if (k.which == ExtraKey.Which.CTRL) mods.ctrlLocked else mods.altLocked)
                // Latched (one-shot) modifiers are filled green; a locked one also carries an amber bar so the two states differ without colour alone being the cue for text.
                Surface(
                    color = if (on) c.acc else c.surf2,
                    contentColor = if (on) c.accInk else c.text,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp).widthIn(min = 48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = k.description
                            if (k is ExtraKey.Mod) stateDescription = if (locked) "locked" else if (on) "on" else "off"
                        }
                        .combinedClickable(onClick = { onKey(k) }, onLongClick = { onLongKey(k) }),
                ) {
                    Box(
                        Modifier.padding(horizontal = 12.dp).then(
                            if (locked) Modifier.drawBehind {
                                drawRoundRect(c.amber, topLeft = androidx.compose.ui.geometry.Offset(size.width * .2f, size.height - 8.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(size.width * .6f, 3.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()))
                            } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.Text(k.label, fontFamily = dev.androkern.app.ui.MonoFamily, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
