package dev.androkern.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactScaleTest {
    @Test fun phonesAreSmallerAndTabletsUnchanged() {
        assertEquals(0.88f, compactScale(360), 0f)
        assertEquals(0.88f, compactScale(419), 0f)
        assertEquals(1f, compactScale(600), 0f)
        assertEquals(1f, compactScale(1152), 0f)
    }

    @Test fun inBetweenWidthsEaseMonotonically() {
        var prev = compactScale(420)
        for (w in 421..600) { val v = compactScale(w); assertTrue(v >= prev); prev = v }
    }
}
