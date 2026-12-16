package dev.androkern.app.desktop

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CornerPadTest {
    @Test fun squareDisplaysNeedNoMargin() {
        assertEquals(0, DesktopEnvironment.cornerPad(0))
        assertEquals(0, DesktopEnvironment.cornerPad(-5))
    }

    @Test fun theMarginMakesTheInsetRectangleCornerVisible() {
        for (r in listOf(40, 96, 120, 180)) {
            val p = DesktopEnvironment.cornerPad(r)
            // The point (p, p) measured from the corner must lie inside the screen arc of radius r.
            val dx = (r - p).toDouble()
            assertTrue(sqrt(2 * dx * dx) <= r, "radius $r margin $p")
            assertTrue(p < r / 2, "margin stays small: $p for $r")
        }
    }
}
