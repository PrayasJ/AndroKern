package dev.androkern.app.desktop

import android.view.KeyEvent

/** Android key codes to Linux evdev codes (linux/input-event-codes.h), for the compositor's wl_keyboard. */
object KeyMap {
    private val map: Map<Int, Int> = buildMap {
        // Letters follow the QWERTY rows in evdev, not the alphabet.
        val rows = listOf("qwertyuiop" to 16, "asdfghjkl" to 30, "zxcvbnm" to 44)
        for ((letters, first) in rows) letters.forEachIndexed { i, ch -> put(KeyEvent.KEYCODE_A + (ch - 'a'), first + i) }
        for (d in 1..9) put(KeyEvent.KEYCODE_0 + d, 1 + d) // 1..9 -> 2..10
        put(KeyEvent.KEYCODE_0, 11)
        for (i in 0..9) put(KeyEvent.KEYCODE_F1 + i, 59 + i) // F1..F10
        put(KeyEvent.KEYCODE_F11, 87); put(KeyEvent.KEYCODE_F12, 88)
        put(KeyEvent.KEYCODE_ESCAPE, 1)
        put(KeyEvent.KEYCODE_MINUS, 12); put(KeyEvent.KEYCODE_EQUALS, 13)
        put(KeyEvent.KEYCODE_DEL, 14); put(KeyEvent.KEYCODE_TAB, 15)
        put(KeyEvent.KEYCODE_LEFT_BRACKET, 26); put(KeyEvent.KEYCODE_RIGHT_BRACKET, 27)
        put(KeyEvent.KEYCODE_ENTER, 28); put(KeyEvent.KEYCODE_NUMPAD_ENTER, 96)
        put(KeyEvent.KEYCODE_CTRL_LEFT, 29); put(KeyEvent.KEYCODE_CTRL_RIGHT, 97)
        put(KeyEvent.KEYCODE_SEMICOLON, 39); put(KeyEvent.KEYCODE_APOSTROPHE, 40); put(KeyEvent.KEYCODE_GRAVE, 41)
        put(KeyEvent.KEYCODE_SHIFT_LEFT, 42); put(KeyEvent.KEYCODE_SHIFT_RIGHT, 54)
        put(KeyEvent.KEYCODE_BACKSLASH, 43)
        put(KeyEvent.KEYCODE_COMMA, 51); put(KeyEvent.KEYCODE_PERIOD, 52); put(KeyEvent.KEYCODE_SLASH, 53)
        put(KeyEvent.KEYCODE_ALT_LEFT, 56); put(KeyEvent.KEYCODE_ALT_RIGHT, 100)
        put(KeyEvent.KEYCODE_SPACE, 57); put(KeyEvent.KEYCODE_CAPS_LOCK, 58)
        put(KeyEvent.KEYCODE_SCROLL_LOCK, 70); put(KeyEvent.KEYCODE_NUM_LOCK, 69)
        put(KeyEvent.KEYCODE_SYSRQ, 99); put(KeyEvent.KEYCODE_BREAK, 119)
        put(KeyEvent.KEYCODE_MOVE_HOME, 102); put(KeyEvent.KEYCODE_DPAD_UP, 103); put(KeyEvent.KEYCODE_PAGE_UP, 104)
        put(KeyEvent.KEYCODE_DPAD_LEFT, 105); put(KeyEvent.KEYCODE_DPAD_RIGHT, 106)
        put(KeyEvent.KEYCODE_MOVE_END, 107); put(KeyEvent.KEYCODE_DPAD_DOWN, 108); put(KeyEvent.KEYCODE_PAGE_DOWN, 109)
        put(KeyEvent.KEYCODE_INSERT, 110); put(KeyEvent.KEYCODE_FORWARD_DEL, 111)
        put(KeyEvent.KEYCODE_META_LEFT, 125); put(KeyEvent.KEYCODE_META_RIGHT, 126)
        put(KeyEvent.KEYCODE_MENU, 139)
        put(KeyEvent.KEYCODE_NUMPAD_EQUALS, 117); put(KeyEvent.KEYCODE_NUMPAD_COMMA, 121)
        put(KeyEvent.KEYCODE_YEN, 124); put(KeyEvent.KEYCODE_RO, 89)
        put(KeyEvent.KEYCODE_SEARCH, 217); put(KeyEvent.KEYCODE_CALCULATOR, 140)
        put(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 164); put(KeyEvent.KEYCODE_MEDIA_STOP, 166)
        put(KeyEvent.KEYCODE_MEDIA_NEXT, 163); put(KeyEvent.KEYCODE_MEDIA_PREVIOUS, 165)
        // Numpad
        for (i in 0..9) put(KeyEvent.KEYCODE_NUMPAD_0 + i, intArrayOf(82, 79, 80, 81, 75, 76, 77, 71, 72, 73)[i])
        put(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, 55); put(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, 74); put(KeyEvent.KEYCODE_NUMPAD_ADD, 78)
        put(KeyEvent.KEYCODE_NUMPAD_DOT, 83); put(KeyEvent.KEYCODE_NUMPAD_DIVIDE, 98)
    }

    /** The evdev code for an Android key code, or null for keys that have none (volume, back, ...). */
    fun evdev(androidKeyCode: Int): Int? = map[androidKeyCode]

    /** Keys Android keeps for itself even while the desktop is in front. */
    fun isSystemKey(androidKeyCode: Int): Boolean = when (androidKeyCode) {
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> true
        else -> false
    }
}
