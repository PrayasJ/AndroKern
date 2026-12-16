package dev.androkern.app.desktop

/**
 * The text of the gesture help (design: PhoneGestures 01). Only gestures the touch layer really implements are listed
 * (docs/TOUCH-TEST-CHECKLIST.md); the designs' edge-swipe and three-finger entries are left out until those are wired.
 */
object GestureHelp {
    data class Row(val gesture: String, val action: String)

    val touch: List<Row> = listOf(
        Row("Tap", "Click"),
        Row("Press and hold", "Right-click"),
        Row("Press, hold, then drag", "Drag, select"),
        Row("Two-finger drag", "Scroll"),
        Row("Pinch", "Zoom, where the app supports it"),
        Row("Two-finger tap", "Middle click"),
    )
}
