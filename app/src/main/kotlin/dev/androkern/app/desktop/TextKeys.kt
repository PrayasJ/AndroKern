package dev.androkern.app.desktop

/**
 * Text to key presses for the key-event-only soft keyboard path (no text field active in the desktop, or a client that
 * takes no text-input): the guest's xkb layout turns evdev codes back into characters, so this assumes the US layout.
 * Characters with no key (accents, emoji, other scripts) are dropped. Pure; used by `KeyTextConnection`.
 */
object TextKeys {
    const val KEY_BACKSPACE = 14
    const val KEY_TAB = 15
    const val KEY_ENTER = 28
    const val KEY_LEFTSHIFT = 42
    const val KEY_SPACE = 57
    const val KEY_DELETE = 111

    /** One key press: [evdev] code and whether Shift is held for it. */
    data class Stroke(val evdev: Int, val shift: Boolean)

    private const val ROW_DIGITS = "1234567890"
    private const val SHIFTED_DIGITS = "!@#\$%^&*()"
    private const val QWERTY = "qwertyuiop"      // evdev 16..25
    private const val HOME_ROW = "asdfghjkl"      // 30..38
    private const val BOTTOM_ROW = "zxcvbnm"      // 44..50

    private val plain = HashMap<Char, Int>()
    private val shifted = HashMap<Char, Int>()

    init {
        ROW_DIGITS.forEachIndexed { i, c -> plain[c] = 2 + i }
        SHIFTED_DIGITS.forEachIndexed { i, c -> shifted[c] = 2 + i }
        QWERTY.forEachIndexed { i, c -> plain[c] = 16 + i }
        HOME_ROW.forEachIndexed { i, c -> plain[c] = 30 + i }
        BOTTOM_ROW.forEachIndexed { i, c -> plain[c] = 44 + i }
        for ((c, code) in listOf('-' to 12, '=' to 13, '[' to 26, ']' to 27, ';' to 39, '\'' to 40, '`' to 41, '\\' to 43, ',' to 51, '.' to 52, '/' to 53)) plain[c] = code
        for ((c, code) in listOf('_' to 12, '+' to 13, '{' to 26, '}' to 27, ':' to 39, '"' to 40, '~' to 41, '|' to 43, '<' to 51, '>' to 52, '?' to 53)) shifted[c] = code
    }

    /** The key press that types [c], or null when the layout has no key for it. */
    fun stroke(c: Char): Stroke? = when {
        c == ' ' -> Stroke(KEY_SPACE, false)
        c == '\n' || c == '\r' -> Stroke(KEY_ENTER, false)
        c == '\t' -> Stroke(KEY_TAB, false)
        c in 'A'..'Z' -> plain[c.lowercaseChar()]?.let { Stroke(it, true) }
        else -> plain[c]?.let { Stroke(it, false) } ?: shifted[c]?.let { Stroke(it, true) }
    }

    /** Key events (evdev, down) that type [text]: Shift goes down around a key that needs it and up straight after. */
    fun events(text: CharSequence): List<Pair<Int, Boolean>> {
        val out = ArrayList<Pair<Int, Boolean>>()
        for (c in text) {
            val s = stroke(c) ?: continue
            if (s.shift) out += KEY_LEFTSHIFT to true
            out += s.evdev to true
            out += s.evdev to false
            if (s.shift) out += KEY_LEFTSHIFT to false
        }
        return out
    }

    /** [before] Backspaces and [after] Deletes. */
    fun deletes(before: Int, after: Int): List<Pair<Int, Boolean>> {
        val out = ArrayList<Pair<Int, Boolean>>()
        repeat(before.coerceIn(0, 256)) { out += KEY_BACKSPACE to true; out += KEY_BACKSPACE to false }
        repeat(after.coerceIn(0, 256)) { out += KEY_DELETE to true; out += KEY_DELETE to false }
        return out
    }
}
