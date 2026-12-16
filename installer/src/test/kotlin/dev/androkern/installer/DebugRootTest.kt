package dev.androkern.installer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DebugRootTest {
    @Test fun releaseBuildsIgnoreTheExtra() {
        assertNull(DebugRoot.resolve(false, "e2e-bash"))
        assertNull(DebugRoot.resolve(false, "../../x"))
    }

    @Test fun debugBuildsAcceptOnlyASafeSegment() {
        assertEquals("e2e-bash", DebugRoot.resolve(true, "e2e-bash"))
        for (bad in listOf("", "..", "../x", "a/b", "a b", "x".repeat(41), "a\u0000b")) assertNull(DebugRoot.resolve(true, bad), bad)
        assertNull(DebugRoot.resolve(true, null))
    }
}
