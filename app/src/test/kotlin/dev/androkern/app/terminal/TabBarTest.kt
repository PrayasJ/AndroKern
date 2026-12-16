package dev.androkern.app.terminal

import android.content.res.Configuration
import dev.androkern.app.desktop.GestureHelp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabBarTest {
    @Test fun `hardware keyboard note shows only for a present, unfolded keyboard`() {
        assertTrue(hardwareKeyboardAttached(Configuration.KEYBOARD_QWERTY, Configuration.HARDKEYBOARDHIDDEN_NO))
        assertFalse(hardwareKeyboardAttached(Configuration.KEYBOARD_NOKEYS, Configuration.HARDKEYBOARDHIDDEN_NO))
        assertFalse(hardwareKeyboardAttached(Configuration.KEYBOARD_QWERTY, Configuration.HARDKEYBOARDHIDDEN_YES))
    }

    @Test fun `gesture help lists each gesture once with an action`() {
        val g = GestureHelp.touch
        assertEquals(g.size, g.map { it.gesture }.toSet().size)
        assertTrue(g.all { it.gesture.isNotBlank() && it.action.isNotBlank() })
        assertTrue(g.any { it.gesture == "Press and hold" && it.action == "Right-click" })
    }
}
