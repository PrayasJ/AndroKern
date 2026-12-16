package dev.androkern.app.setup

import dev.androkern.installer.catalog.App
import dev.androkern.installer.catalog.AppGroup
import dev.androkern.installer.catalog.Catalog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppChoicesTest {
    private fun app(id: String, group: AppGroup, name: String, mb: Int) = App(id, group, name, "note.", listOf(id), null, null, emptyList(), emptyList(), mb)
    private val apps = listOf(
        app("firefox", AppGroup.BROWSER, "Firefox", 250), app("chrome", AppGroup.BROWSER, "Google Chrome", 450),
        app("vscode", AppGroup.EDITOR, "Visual Studio Code", 700), app("zed", AppGroup.EDITOR, "Zed", 300), app("cursor", AppGroup.EDITOR, "Cursor", 700),
    )
    private val browsers = AppChoices.groupIds(apps, AppGroup.BROWSER)
    private val editors = AppChoices.groupIds(apps, AppGroup.EDITOR)

    @Test fun browserGroupOffersNoneEachBrowserAndBoth() {
        val o = AppChoices.options(apps, AppGroup.BROWSER)
        assertEquals(listOf("None", "Firefox", "Google Chrome", "Both"), o.map { it.label })
        assertEquals(setOf("firefox", "chrome"), o.last().ids)
        assertEquals(emptySet(), o.first().ids)
    }

    @Test fun editorGroupIsOneAtATimeWithNone() {
        val o = AppChoices.options(apps, AppGroup.EDITOR)
        assertEquals(listOf("None", "Visual Studio Code", "Zed", "Cursor"), o.map { it.label })
    }

    @Test fun aSelectionMapsToTheMatchingOptionOfEachGroup() {
        val sel = setOf("chrome", "firefox", "zed")
        assertEquals(3, AppChoices.indexOf(AppChoices.options(apps, AppGroup.BROWSER), browsers, sel))
        assertEquals(2, AppChoices.indexOf(AppChoices.options(apps, AppGroup.EDITOR), editors, sel))
        assertEquals(0, AppChoices.indexOf(AppChoices.options(apps, AppGroup.EDITOR), editors, setOf("firefox")))
        // two editors (only possible by editing the state by hand) match no single option, so nothing is silently dropped
        assertEquals(-1, AppChoices.indexOf(AppChoices.options(apps, AppGroup.EDITOR), editors, setOf("zed", "cursor")))
    }

    @Test fun pickingInOneGroupLeavesTheOtherAlone() {
        val browserOpts = AppChoices.options(apps, AppGroup.BROWSER)
        val editorOpts = AppChoices.options(apps, AppGroup.EDITOR)
        var sel = setOf("firefox")
        sel = AppChoices.withChoice(sel, editors, editorOpts[3])      // Cursor
        assertEquals(setOf("firefox", "cursor"), sel)
        sel = AppChoices.withChoice(sel, browsers, browserOpts[2])    // Chrome instead of Firefox
        assertEquals(setOf("chrome", "cursor"), sel)
        sel = AppChoices.withChoice(sel, editors, editorOpts[0])      // no editor
        assertEquals(setOf("chrome"), sel)
        sel = AppChoices.withChoice(sel, browsers, browserOpts[0])
        assertEquals(emptySet(), sel)
    }

    @Test fun totalsAndSummary() {
        assertEquals(600, AppChoices.totalMb(600, apps, emptySet()))
        assertEquals(600 + 250 + 300, AppChoices.totalMb(600, apps, setOf("firefox", "zed")))
        assertEquals("No extra apps", AppChoices.summary(apps, emptySet()))
        assertEquals("Firefox", AppChoices.summary(apps, setOf("firefox")))
        assertEquals("Firefox and Zed", AppChoices.summary(apps, setOf("firefox", "zed")))
    }

    @Test fun theShippedCatalogGivesTheFourAndFourOptionsTheSetupPromises() {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "catalog/apps/index.conf").isFile) d = d.parentFile
        val catalog = Catalog { File(d!!, "catalog/$it").readText() }
        assertEquals(listOf("None", "Firefox", "Google Chrome", "Both"), AppChoices.options(catalog.apps, AppGroup.BROWSER).map { it.label })
        assertEquals(listOf("None", "Visual Studio Code", "Zed", "Cursor"), AppChoices.options(catalog.apps, AppGroup.EDITOR).map { it.label })
        assertTrue(AppChoices.hasDownload(catalog.apps, setOf("zed")) && !AppChoices.hasDownload(catalog.apps, setOf("chrome")))
    }
}
