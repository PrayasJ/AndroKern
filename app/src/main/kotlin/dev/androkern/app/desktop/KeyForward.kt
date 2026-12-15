package dev.androkern.app.desktop

/**
 * Hardware keyboard to compositor keys. Uses the physical scan code (which is the evdev code) when Android gives one, so
 * the guest's xkb layout decides what a key types regardless of the Android layout; soft keyboards have no scan code and
 * go through [KeyMap]. Auto repeat is left to the clients (the compositor sends `wl_keyboard.repeat_info`), so Android's
 * repeated key-downs are dropped. Pressed keys are tracked so they can all be released when focus is lost.
 */
class KeyForwarder {
    private val pressed = LinkedHashSet<Int>()

    /** The operations for one key event ([down] false is a key-up); empty for repeats, system keys and unknown keys. */
    fun onKey(down: Boolean, repeatCount: Int, keyCode: Int, scanCode: Int): List<Op.Key> {
        val code = evdevFor(keyCode, scanCode) ?: return emptyList()
        return if (down) {
            if (repeatCount > 0 || !pressed.add(code)) emptyList() else listOf(Op.Key(code, true))
        } else {
            if (pressed.remove(code)) listOf(Op.Key(code, false)) else emptyList()
        }
    }

    /** Key-ups for everything still held. */
    fun releaseAll(): List<Op.Key> = pressed.map { Op.Key(it, false) }.also { pressed.clear() }

    companion object {
        /** Highest evdev code a physical keyboard scan code may have (KEY_MAX). */
        private const val KEY_MAX = 0x2ff

        fun evdevFor(keyCode: Int, scanCode: Int): Int? {
            if (KeyMap.isSystemKey(keyCode)) return null
            if (scanCode in 1..KEY_MAX) return scanCode
            return KeyMap.evdev(keyCode)
        }
    }
}
