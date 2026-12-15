package dev.androkern.app.desktop

/** What the user is operating the desktop with right now. Phase 5 uses it for touch-sized or compact chrome. */
enum class InputMode { Touch, Pointer }

enum class InputDevice { Touch, Mouse, Stylus, Keyboard }

/**
 * Input mode by last-used device, debounced: the other mode's device has to keep being used for [debounceMs] (an event
 * of that device at least that long after its first one, with no event of the current mode's device in between) before
 * the mode switches. Keyboard use never changes the mode (it says nothing about how the pointer is driven). [override]
 * pins a mode (a manual setting); null means automatic. Pure: the caller supplies the time.
 */
class InputModeDetector(private val debounceMs: Long = 1000, initial: InputMode = InputMode.Touch) {
    var override: InputMode? = null
    private var current = initial
    private var candidateSince = -1L

    /** The effective mode. */
    val mode: InputMode get() = override ?: current

    /** Records input from [device] at [t] and returns the mode in effect. */
    fun onInput(device: InputDevice, t: Long): InputMode {
        val seen = when (device) {
            InputDevice.Touch -> InputMode.Touch
            InputDevice.Mouse, InputDevice.Stylus -> InputMode.Pointer
            InputDevice.Keyboard -> return mode
        }
        if (seen == current) {
            candidateSince = -1
        } else if (candidateSince < 0) {
            candidateSince = t
        } else if (t - candidateSince >= debounceMs) {
            current = seen
            candidateSince = -1
        }
        return mode
    }
}
