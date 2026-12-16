package dev.androkern.app.gallery

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Guards the debug screen gallery: every screen id is unique and stable, every screen says what fake state it draws (and has the
 * content that draws it), points at a real design board and source file, and docs/SCREEN-INVENTORY.md lists exactly the registry.
 * Regenerate the inventory table with `scripts/gallery.sh inventory <pulled run dir>` after adding a screen.
 */
class GalleryRegistryTest {
    private val screens get() = GalleryRegistry.screens
    private val inventory = File("../docs/SCREEN-INVENTORY.md")

    @Test fun idsAreUniqueAndWellFormed() {
        val ids = screens.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "duplicate ids: ${ids.groupBy { it }.filter { it.value.size > 1 }.keys}")
        for (id in ids) assertTrue(Regex("[a-z0-9]+(\\.[a-z0-9]+(-[a-z0-9]+)*)+").matches(id), "bad id '$id' (group.name-with-dashes, lowercase)")
        assertTrue(screens.size >= 100, "the gallery covers ${screens.size} screens")
    }

    @Test fun everyScreenHasAFakeStateAndContent() {
        for (s in screens) {
            assertTrue(s.title.isNotBlank() && s.group.isNotBlank(), "${s.id}: title and group")
            assertTrue(s.fake.isNotBlank(), "${s.id}: say which fake state it draws")
            assertNotNull(s.content, "${s.id}: content")
        }
    }

    @Test fun boardsAndSourcesExist() {
        val boards = File("../design/canvas")
        val roots = listOf("src/main/kotlin/dev/androkern/app", "src/github/kotlin/dev/androkern/app", "src/fdroid/kotlin/dev/androkern/app")
        for (s in screens) {
            if (s.board != "-") assertTrue(File(boards, "${s.board}.dc.html").isFile, "${s.id}: design/canvas/${s.board}.dc.html is missing")
            val src = s.source.removePrefix("github/")
            assertTrue(roots.any { File(it, src).isFile }, "${s.id}: source '${s.source}' not found")
        }
    }

    @Test fun configIdsRoundTrip() {
        assertEquals(16, GalleryConfig.all.size)
        for (c in GalleryConfig.all) assertEquals(c, GalleryConfig.parse(c.id))
        assertEquals("phone-dark-1.0", GalleryConfig(GallerySize.Phone, true, 1.0f).id)
    }

    @Test fun inventoryListsExactlyTheRegistry() {
        assertTrue(inventory.isFile, "docs/SCREEN-INVENTORY.md is missing")
        val listed = Regex("^- \\[[ x~!]\\] `([^`]+)`", RegexOption.MULTILINE).findAll(inventory.readText()).map { it.groupValues[1] }.toList()
        assertEquals(screens.map { it.id }.toSet(), listed.toSet(), "inventory out of date: run scripts/gallery.sh inventory")
        assertEquals(listed.size, listed.toSet().size, "an id is listed twice in the inventory")
    }
}
