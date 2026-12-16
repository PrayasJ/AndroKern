package dev.androkern.app.desktop

/** The focused text field as the compositor reports it (zwp_text_input_v3). Offsets are UTF-8 bytes, as in the protocol. */
data class ImeField(
    val active: Boolean = false,
    val hint: Int = 0,
    val purpose: Int = 0,
    val text: String = "",
    val cursorBytes: Int = 0,
    val anchorBytes: Int = 0,
    /** Cursor rectangle in view pixels. */
    val x: Int = 0, val y: Int = 0, val w: Int = 0, val h: Int = 0,
    /** The client cannot take protocol deletes (terminal, or no surrounding text): deletes become key presses. */
    val useKeys: Boolean = false,
) {
    val cursor: Int get() = Utf8.charIndex(text, cursorBytes)
    val anchor: Int get() = Utf8.charIndex(text, anchorBytes)
    /** What changes the keyboard that has to be shown (not the text or cursor). */
    val kind: List<Int> get() = listOf(if (active) 1 else 0, hint, purpose, if (useKeys) 1 else 0)
}

/** One batch of edits for a single `done`, as the compositor takes it (see `nativeImeEdit`). */
data class ImeEdit(
    val commit: String? = null,
    /** null: preedit untouched; "": clear it. */
    val preedit: String? = null,
    val preeditBegin: Int = 0,
    val preeditEnd: Int = 0,
    val deleteBeforeBytes: Int = 0, val deleteAfterBytes: Int = 0,
    val deleteBeforeChars: Int = 0, val deleteAfterChars: Int = 0,
) {
    val isEmpty: Boolean get() = commit == null && preedit == null && deleteBeforeBytes + deleteAfterBytes + deleteBeforeChars + deleteAfterChars == 0
}

object Utf8 {
    /** UTF-8 bytes of the UTF-16 range [from, to) of [s]. */
    fun len(s: String, from: Int = 0, to: Int = s.length): Int {
        var n = 0; var i = from.coerceIn(0, s.length); val end = to.coerceIn(0, s.length)
        while (i < end) {
            val c = s[i]
            when {
                c.code < 0x80 -> n += 1
                c.code < 0x800 -> n += 2
                Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(s[i + 1]) -> { n += 4; i++ }
                else -> n += 3
            }
            i++
        }
        return n
    }

    /** The UTF-16 index of a byte offset in [s]; clamped, and rounded down inside a character. */
    fun charIndex(s: String, byteOffset: Int): Int {
        var bytes = 0; var i = 0
        while (i < s.length) {
            val step = if (Character.isHighSurrogate(s[i]) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) 2 else 1
            val b = len(s, i, i + step)
            if (bytes + b > byteOffset) return i
            bytes += b; i += step
        }
        return s.length
    }
}

/**
 * The state behind an Android `InputConnection`: remembers the field's text, selection and the composing text, turns the
 * connection's calls into [ImeEdit]s (one per batch) and answers the queries the keyboard makes. Pure: no Android
 * classes, so it is unit tested on the host.
 *
 * The compositor's surrounding text excludes the preedit, so [composing] is kept apart and only added to what the keyboard
 * reads.
 */
class ImeSession(private val sendEdit: (ImeEdit) -> Unit, private val sendKeys: (List<Int>) -> Unit = {}) {
    private var text = ""
    private var selStart = 0
    private var selEnd = 0
    private var composing = ""
    private var useKeys = false
    private var batchDepth = 0
    private var pending: Pending? = null

    private class Pending {
        var commit: String? = null
        var preedit: String? = null
        var pb = 0; var pe = 0
        var delBB = 0; var delAB = 0; var delBC = 0; var delAC = 0
        fun touched() = commit != null || preedit != null
        fun toEdit() = ImeEdit(commit, preedit, pb, pe, delBB, delAB, delBC, delAC)
    }

    /** A new snapshot of the field from the compositor. */
    fun onField(f: ImeField) {
        if (!f.active) { composing = ""; pending = null; batchDepth = 0; text = ""; selStart = 0; selEnd = 0; return }
        useKeys = f.useKeys
        text = f.text
        selStart = minOf(f.anchor, f.cursor); selEnd = maxOf(f.anchor, f.cursor)
    }

    val composingText: String get() = composing
    val selection: Pair<Int, Int> get() = selStart to selEnd

    fun beginBatch(): Boolean { batchDepth++; return true }
    fun endBatch(): Boolean { if (batchDepth > 0) batchDepth--; if (batchDepth == 0) flush(); return batchDepth > 0 }

    fun commitText(s: CharSequence, newCursorPos: Int): Boolean {
        val p = pend()
        val str = s.toString()
        p.commit = (p.commit ?: "") + str
        if (composing.isNotEmpty() || !p.preedit.isNullOrEmpty()) { p.preedit = ""; p.pb = 0; p.pe = 0 }
        // Keep our copy of the field in step until the client sends the real one.
        val a = selStart.coerceIn(0, text.length); val b = selEnd.coerceIn(a, text.length)
        text = text.substring(0, a) + str + text.substring(b)
        selStart = a + str.length; selEnd = selStart
        composing = ""
        return done()
    }

    fun setComposingText(s: CharSequence, newCursorPos: Int): Boolean {
        val p = pend()
        val str = s.toString()
        val c = if (newCursorPos > 0) Utf8.len(str) else 0
        p.preedit = str; p.pb = c; p.pe = c
        composing = str
        return done()
    }

    fun finishComposingText(): Boolean {
        if (composing.isEmpty()) return true
        val p = pend()
        p.commit = (p.commit ?: "") + composing
        p.preedit = ""; p.pb = 0; p.pe = 0
        val a = selStart.coerceIn(0, text.length)
        text = text.substring(0, a) + composing + text.substring(a)
        selStart = a + composing.length; selEnd = selStart
        composing = ""
        return done()
    }

    /** [before] and [after] are UTF-16 units around the cursor. */
    fun deleteSurroundingText(before: Int, after: Int): Boolean {
        if (before < 0 || after < 0) return false
        if (composing.isNotEmpty() && before > 0) {
            // The keyboard edits the word it is composing: shorten the preedit instead of touching the field; whatever is
            // left of [before] (and [after]) goes on to the text around it.
            val cut = minOf(before, composing.length)
            val rest = before - cut
            setComposingText(composing.dropLast(cut), 1)
            return if (rest > 0 || after > 0) deleteSurroundingText(rest, after) else true
        }
        if (pending?.touched() == true) flush() // a delete is relative to the text before the pending commit
        val a = selStart.coerceIn(0, text.length); val b = selEnd.coerceIn(a, text.length)
        val from = (a - before).coerceAtLeast(0); val to = (b + after).coerceAtMost(text.length)
        val known = text.isNotEmpty()
        val p = pend()
        p.delBC += if (known) Character.codePointCount(text, from, a) else before
        p.delAC += if (known) Character.codePointCount(text, b, to) else after
        p.delBB += if (known) Utf8.len(text, from, a) else before
        p.delAB += if (known) Utf8.len(text, b, to) else after
        text = text.substring(0, from) + text.substring(to)
        selStart = from; selEnd = from
        return done()
    }

    /**
     * The keyboard re-opens a word for editing (backspace into a word, tapping an autocorrected word). Text-input v3 cannot
     * mark existing text as preedit, so a region that ends at the cursor is taken out of the field and re-sent as preedit
     * (delete + preedit in one `done`). Anything else is ignored, which only costs the keyboard its suggestions.
     */
    fun setComposingRegion(start: Int, end: Int): Boolean {
        val a = minOf(start, end); val b = maxOf(start, end)
        if (a == b) return finishComposingText()
        if (composing.isNotEmpty()) {
            if (a == selStart && b == selStart + composing.length) return true // already that
            finishComposingText() // coordinates are the same before and after the commit
        }
        if (useKeys || selStart != selEnd || b != selStart || a < 0 || b > text.length) return true
        val word = text.substring(a, b)
        if (word.any { it == '\n' }) return true
        beginBatch()
        deleteSurroundingText(b - a, 0)
        setComposingText(word, 1)
        endBatch()
        return true
    }

    fun deleteSurroundingTextInCodePoints(before: Int, after: Int): Boolean {
        val a = selStart.coerceIn(0, text.length); val b = selEnd.coerceIn(a, text.length)
        var i = a; var n = 0
        while (n < before && i > 0) { i = Character.offsetByCodePoints(text, i, -1); n++ }
        var j = b; n = 0
        while (n < after && j < text.length) { j = Character.offsetByCodePoints(text, j, 1); n++ }
        return deleteSurroundingText(a - i, j - b)
    }

    /**
     * The protocol has no way to move the cursor, so a collapsed move becomes Left/Right key presses (what dragging the
     * space bar sends). Anything else is only recorded.
     */
    fun setSelection(start: Int, end: Int): Boolean {
        flush()
        if (start == end && selStart == selEnd && composing.isEmpty()) {
            val delta = start - selStart
            if (delta != 0) sendKeys(List(minOf(kotlin.math.abs(delta), 64)) { if (delta < 0) KEY_LEFT else KEY_RIGHT })
        }
        selStart = minOf(start, end).coerceIn(0, text.length); selEnd = maxOf(start, end).coerceIn(0, text.length)
        return true
    }

    fun textBeforeCursor(n: Int): String {
        val a = selStart.coerceIn(0, text.length)
        return (text.substring(0, a) + composing).takeLast(n.coerceAtLeast(0))
    }

    fun textAfterCursor(n: Int): String {
        val b = selEnd.coerceIn(0, text.length)
        return text.substring(b).take(n.coerceAtLeast(0))
    }

    fun selectedText(): String? {
        val a = selStart.coerceIn(0, text.length); val b = selEnd.coerceIn(a, text.length)
        return if (a == b) null else text.substring(a, b)
    }

    private fun pend(): Pending = pending ?: Pending().also { pending = it }

    private fun done(): Boolean { if (batchDepth == 0) flush(); return true }

    private fun flush() {
        val p = pending ?: return
        pending = null
        val e = p.toEdit()
        if (!e.isEmpty) sendEdit(e)
    }

    companion object {
        const val KEY_LEFT = 105
        const val KEY_RIGHT = 106
    }
}

/**
 * When the soft keyboard should be on screen for the focused text field: shown as soon as a field becomes active, hidden
 * a moment after the last one goes away (Qt sends disable and enable back to back on the same field, which must not make
 * the keyboard flicker). Pure; the caller supplies time and runs a timer for [deadline].
 */
class ImeVisibility(private val hideDelayMs: Long = 250) {
    enum class Action { None, Show, Hide }

    private var shown = false
    private var hideAt = -1L

    fun onActive(active: Boolean, t: Long): Action {
        if (active) {
            hideAt = -1
            if (!shown) { shown = true; return Action.Show }
        } else if (shown && hideAt < 0) {
            hideAt = t + hideDelayMs
        }
        return Action.None
    }

    fun deadline(): Long? = if (hideAt >= 0) hideAt else null

    fun onTimer(t: Long): Action {
        if (hideAt in 0..t) { hideAt = -1; shown = false; return Action.Hide }
        return Action.None
    }

    /** The user dismissed the keyboard (Back): do not show it again until the next activation. */
    fun onDismissed() { shown = false; hideAt = -1 }
}

/** `zwp_text_input_v3` purpose and hint values to Android `InputType` bits. */
object ImeKind {
    private const val CLASS_TEXT = 0x1; private const val CLASS_NUMBER = 0x2; private const val CLASS_PHONE = 0x3; private const val CLASS_DATETIME = 0x4
    private const val V_URI = 0x10; private const val V_EMAIL = 0x20; private const val V_PERSON_NAME = 0x60; private const val V_PASSWORD = 0x80
    private const val V_VISIBLE_PASSWORD = 0x90
    private const val F_CAP_SENTENCES = 0x4000; private const val F_AUTO_CORRECT = 0x8000
    private const val F_MULTI_LINE = 0x20000; private const val F_NO_SUGGESTIONS = 0x80000
    private const val N_DECIMAL = 0x2000; private const val N_PASSWORD = 0x10
    private const val D_DATE = 0x10; private const val D_TIME = 0x20

    const val PURPOSE_ALPHA = 1; const val PURPOSE_DIGITS = 2; const val PURPOSE_NUMBER = 3; const val PURPOSE_PHONE = 4
    const val PURPOSE_URL = 5; const val PURPOSE_EMAIL = 6; const val PURPOSE_NAME = 7; const val PURPOSE_PASSWORD = 8
    const val PURPOSE_PIN = 9; const val PURPOSE_DATE = 10; const val PURPOSE_TIME = 11; const val PURPOSE_DATETIME = 12
    const val PURPOSE_TERMINAL = 13
    private const val HINT_SPELLCHECK = 0x2; private const val HINT_AUTO_CAP = 0x4; private const val HINT_HIDDEN = 0x40
    private const val HINT_SENSITIVE = 0x80; private const val HINT_MULTILINE = 0x200

    fun inputType(purpose: Int, hint: Int): Int {
        val noSuggest = if (hint and (HINT_HIDDEN or HINT_SENSITIVE) != 0) F_NO_SUGGESTIONS else 0
        val multi = if (hint and HINT_MULTILINE != 0) F_MULTI_LINE else 0
        val text = CLASS_TEXT or noSuggest or multi or
            (if (hint and HINT_AUTO_CAP != 0) F_CAP_SENTENCES else 0) or (if (hint and HINT_SPELLCHECK != 0) F_AUTO_CORRECT else 0)
        return when (purpose) {
            PURPOSE_DIGITS -> CLASS_NUMBER
            PURPOSE_NUMBER -> CLASS_NUMBER or N_DECIMAL
            PURPOSE_PIN -> CLASS_NUMBER or N_PASSWORD
            PURPOSE_PHONE -> CLASS_PHONE
            PURPOSE_URL -> CLASS_TEXT or V_URI or noSuggest
            PURPOSE_EMAIL -> CLASS_TEXT or V_EMAIL or noSuggest
            PURPOSE_NAME -> text or V_PERSON_NAME
            PURPOSE_PASSWORD -> CLASS_TEXT or V_PASSWORD
            PURPOSE_DATE -> CLASS_DATETIME or D_DATE
            PURPOSE_TIME -> CLASS_DATETIME or D_TIME
            PURPOSE_DATETIME -> CLASS_DATETIME
            // A terminal wants every key as typed: no suggestions, no composing.
            PURPOSE_TERMINAL -> CLASS_TEXT or V_VISIBLE_PASSWORD or F_NO_SUGGESTIONS
            else -> text
        }
    }
}
