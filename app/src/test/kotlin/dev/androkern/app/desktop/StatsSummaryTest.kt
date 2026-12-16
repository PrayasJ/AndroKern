package dev.androkern.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class StatsSummaryTest {
    @Test fun readsFpsAndWindows() =
        assertEquals("60 fps · 2 windows", StatsSummary.summary("""{"fps":59.8,"p50_ms":1.00,"clients":3,"windows":2}"""))

    @Test fun singularWindow() = assertEquals("30 fps · 1 window", StatsSummary.summary("""{"fps":30.0,"windows":1}"""))

    @Test fun idleHidesFps() = assertEquals("0 windows", StatsSummary.summary("""{"fps":0.0,"windows":0}"""))

    @Test fun blankAndGarbage() {
        assertEquals("", StatsSummary.summary(""))
        assertEquals("", StatsSummary.summary("nope"))
    }
}
