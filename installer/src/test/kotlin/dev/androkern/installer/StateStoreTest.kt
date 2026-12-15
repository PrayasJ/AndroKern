package dev.androkern.installer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class StateStoreTest {
    private fun store() = StateStore(File(tempRoot(), "state.properties"))

    @Test fun freshInstallIsSchemaZero() = assertEquals(AppState(), store().load())

    @Test fun roundTripPreservesValuesAndSpecialCharacters() {
        val s = store()
        val st = AppState(3).with("a", "x=y\nz\\w").with("component.gui", "1.2")
        s.save(st)
        assertEquals(st, s.load())
    }

    @Test fun unknownKeysSurviveUpdates() {
        val s = store()
        s.save(AppState(2).with("from.future", "keep"))
        s.update { it.with("other", "1") }
        assertEquals("keep", s.load().get("from.future"))
    }

    @Test fun corruptFileIsAnErrorNotAReset() {
        val f = File(tempRoot(), "state.properties")
        f.writeText("garbage without equals\n")
        assertFailsWith<CorruptStateException> { StateStore(f).load() }
        f.writeText("a=1\n") // no schema
        assertFailsWith<CorruptStateException> { StateStore(f).load() }
    }

    @Test fun removingAKeyWorks() {
        val s = store()
        s.save(AppState(1).with("k", "v"))
        s.update { it.with("k", null) }
        assertNull(s.load().get("k"))
    }
}
