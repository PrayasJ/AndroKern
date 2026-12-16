package dev.androkern.app.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Gboard-style call sequences (typing, autocorrect, swipe typing, backspace into a word) through [ImeSession], and [TextKeys]. */
class ImeCompositionTest {
    private val sent = mutableListOf<ImeEdit>()
    private fun session(text: String = "", cursor: Int = text.length, useKeys: Boolean = false) = ImeSession({ sent += it }).also {
        it.onField(ImeField(active = true, text = text, cursorBytes = Utf8.len(text, 0, cursor), anchorBytes = Utf8.len(text, 0, cursor), useKeys = useKeys))
    }

    @Test fun typingAWordThenSpaceCommitsOnce() {
        val s = session()
        s.setComposingText("h", 1); s.setComposingText("he", 1); s.setComposingText("hey", 1)
        s.commitText("hey ", 1)
        assertEquals(ImeEdit(commit = "hey ", preedit = ""), sent.last())
        assertEquals("", s.composingText)
        assertEquals("hey ", s.textBeforeCursor(10))
    }

    @Test fun autocorrectInOneBatchReplacesThePreedit() {
        val s = session()
        s.setComposingText("teh", 1); sent.clear()
        s.beginBatch(); s.setComposingText("the", 1); s.commitText("the ", 1); s.endBatch()
        assertEquals(ImeEdit(commit = "the ", preedit = ""), sent.single())
    }

    @Test fun swipeTypingCommitsWordWithTrailingSpaceAfterOtherText() {
        val s = session("hi ")
        s.commitText("world ", 1)
        assertEquals(ImeEdit(commit = "world "), sent.single())
        assertEquals("hi world ", s.textBeforeCursor(20))
    }

    @Test fun commitThenComposeInOneBatchKeepsOrder() {
        val s = session()
        s.beginBatch(); s.commitText("hello ", 1); s.setComposingText("w", 1); s.endBatch()
        assertEquals(ImeEdit(commit = "hello ", preedit = "w", preeditBegin = 1, preeditEnd = 1), sent.single())
    }

    @Test fun backspaceDeeperThanTheComposingWordDeletesTheRest() {
        val s = session("ab ")
        s.setComposingText("cd", 1); sent.clear()
        s.deleteSurroundingText(3, 0)
        // preedit cleared, then one char before the cursor removed; both in the same sequence of edits
        assertEquals(ImeEdit(preedit = ""), sent[0])
        assertEquals(ImeEdit(deleteBeforeBytes = 1, deleteBeforeChars = 1), sent[1])
        assertEquals("ab", s.textBeforeCursor(10))
    }

    @Test fun backspaceIntoAWordReopensItAsPreedit() {
        val s = session("say hello")
        assertEquals(true, s.setComposingRegion(4, 9))
        assertEquals(ImeEdit(preedit = "hello", preeditBegin = 5, preeditEnd = 5, deleteBeforeBytes = 5, deleteBeforeChars = 5), sent.single())
        assertEquals("hello", s.composingText)
        // the keyboard then edits it; the next setComposingText replaces rather than appends
        s.setComposingText("hell", 1)
        assertEquals(ImeEdit(preedit = "hell", preeditBegin = 4, preeditEnd = 4), sent.last())
        assertEquals("say hell", s.textBeforeCursor(20))
    }

    @Test fun composingRegionElsewhereIsIgnored() {
        val s = session("say hello", cursor = 3)
        s.setComposingRegion(4, 9)
        assertEquals(emptyList(), sent)
    }

    @Test fun composingRegionInAKeyFieldIsIgnored() {
        val s = session("", useKeys = true)
        s.setComposingRegion(0, 3)
        assertEquals(emptyList(), sent)
    }

    @Test fun emptyRegionFinishesComposing() {
        val s = session()
        s.setComposingText("abc", 1); sent.clear()
        s.setComposingRegion(0, 0)
        assertEquals(ImeEdit(commit = "abc", preedit = ""), sent.single())
    }

    @Test fun finishComposingCommitsTheWordOnFocusLoss() {
        val s = session()
        s.setComposingText("half", 1); sent.clear()
        s.finishComposingText()
        assertEquals(ImeEdit(commit = "half", preedit = ""), sent.single())
        s.finishComposingText()
        assertEquals(1, sent.size, "nothing left to finish")
    }

    @Test fun emojiAreMeasuredInUtf8() {
        val s = session("a😀")
        s.deleteSurroundingText(2, 0)
        assertEquals(ImeEdit(deleteBeforeBytes = 4, deleteBeforeChars = 1), sent.single())
        s.commitText("é", 1)
        assertEquals("é", sent.last().commit)
    }

    @Test fun selectedTextIsOfferedToTheKeyboard() {
        val s = ImeSession({ sent += it })
        s.onField(ImeField(active = true, text = "hello world", cursorBytes = 5, anchorBytes = 0))
        assertEquals("hello", s.selectedText())
        assertNull(ImeSession({}).selectedText())
    }

    // ---- TextKeys: the key-event-only path ----

    @Test fun lowercaseTypesPlainKeys() {
        assertEquals(listOf(35 to true, 35 to false, 18 to true, 18 to false), TextKeys.events("he"))
    }

    @Test fun uppercaseAndSymbolsWrapShift() {
        assertEquals(listOf(42 to true, 30 to true, 30 to false, 42 to false), TextKeys.events("A"))
        assertEquals(TextKeys.Stroke(2, true), TextKeys.stroke('!'))
        assertEquals(TextKeys.Stroke(13, true), TextKeys.stroke('+'))
        assertEquals(TextKeys.Stroke(40, true), TextKeys.stroke('"'))
        assertEquals(TextKeys.Stroke(53, false), TextKeys.stroke('/'))
    }

    @Test fun whitespaceKeys() {
        assertEquals(TextKeys.Stroke(57, false), TextKeys.stroke(' '))
        assertEquals(TextKeys.Stroke(28, false), TextKeys.stroke('\n'))
        assertEquals(TextKeys.Stroke(15, false), TextKeys.stroke('\t'))
    }

    @Test fun everyAsciiPrintableHasAKey() {
        for (c in ' '..'~') assert(TextKeys.stroke(c) != null) { "no key for '$c'" }
    }

    @Test fun charactersWithoutAKeyAreDropped() {
        assertEquals(emptyList(), TextKeys.events("é😀"))
        assertEquals(TextKeys.events("ab"), TextKeys.events("aé😀b"))
    }

    @Test fun deletesAreBackspaceThenDelete() {
        assertEquals(listOf(14 to true, 14 to false, 111 to true, 111 to false), TextKeys.deletes(1, 1))
    }
}
