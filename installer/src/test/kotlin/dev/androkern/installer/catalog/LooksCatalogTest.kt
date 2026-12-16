package dev.androkern.installer.catalog

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The shipped `catalog/looks/` (docs/LOOK-STUDIO-SPEC.md section 2) and the parser's refusals. */
class LooksCatalogTest {
    private val dir: File = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "catalog") }.first { it.isDirectory }
    private fun parse(edit: (String, String) -> String = { _, t -> t }) = LookCatalog.parse { p -> edit(p, File(dir, p).readText()) }
    private val cat = parse()

    @Test fun everyShippedOptionParsesAndTheAreasAreComplete() {
        assertEquals(listOf("appearance", "gtk", "icons", "cursor", "font", "mono", "panel", "chrome", "wallpaper", "terminal", "desktop"), cat.areas.map { it.id })
        for (a in cat.areas) { assertTrue(a.options.isNotEmpty(), a.id); assertNotNull(a.option(a.default), "${a.id} default") }
        assertTrue(cat.allOptions.size >= 60, "popular options for every area")
        assertEquals(cat.allOptions.size, cat.allOptions.map { it.ref }.toSet().size)
        assertEquals("#3DDC97", cat.defaultAccent)
        assertEquals(10, cat.accents.size)
        assertEquals("#0B7A52", cat.accents.first().lightHex)
    }

    @Test fun theDefaultLookNeedsNothingToBeDownloaded() {
        // Skip must work offline: every default is built in (its packages, if any, are add-on core packages)
        for (a in cat.areas) assertTrue(a.defaultOption.builtin, "${a.id}/${a.default} must be builtin")
        val core = Catalog { File(dir, it).readText() }.guiXfce.packages.toSet()
        for (a in cat.areas) for (p in a.defaultOption.packages) assertTrue(p in core, "default ${a.id}/${a.default} needs $p, which is not an add-on core package")
        for (o in cat.allOptions.filter { it.builtin }) for (p in o.packages) assertTrue(p in core, "builtin ${o.ref} lists $p, which is not an add-on core package")
    }

    @Test fun optionsThatInstallSomethingSayHowBigItIs() {
        for (o in cat.allOptions.filter { it.needsInstall }) {
            assertTrue(o.diskMb > 0, "${o.ref} has packages or a download but no disk.mb")
            assertTrue(o.licence.isNotBlank(), "${o.ref} needs a licence")
        }
        val papirus = cat.option("icons", "papirus")!!
        assertTrue(papirus.diskMb > 100, "papirus is large and the UI must be able to warn: ${papirus.diskMb}")
    }

    @Test fun pinnedDownloadsAreChecksummedHttpsTarballs() {
        val nordic = cat.option("gtk", "nordic")!!
        val d = nordic.downloads.single()
        assertTrue(d.url.startsWith("https://github.com/EliverLara/Nordic/releases/download/v2.2.0/"))
        assertEquals("d162d694e13bec518636b193fbe84ccea44da9a81a89015c6713f6b258ee36d5", d.sha256)
        assertEquals(579568L, d.size)
        assertEquals("/usr/share/themes", d.guestDir)
        assertEquals("dark", nordic.forcesAppearance)
    }

    @Test fun generatedThemesCarryACompletePaletteForTheirVariants() {
        val keys = listOf("base_color", "text_color", "bg_color", "fg_color", "selected_fg_color", "selected_bg_color", "borders_color", "headerbar_color", "menu_color", "popover_bg_color", "sidebar_bg_color", "warning_color", "error_color", "success_color")
        for (o in cat.areas.first { it.id == "gtk" }.options) for (scheme in listOf("dark", "light")) {
            val pal = o.recipe["palette.$scheme"]!!.split(';').associate { it.substringBefore(':') to it.substringAfter(':') }
            assertEquals(keys.toSet(), pal.keys, "${o.ref} $scheme")
            for ((k, v) in pal) assertTrue(LookIds.HEX.matches(v), "${o.ref} $scheme $k=$v")
        }
        // the bundle the guest compiles must have exactly the placeholders the script fills
        val scss = cat.adwaitaScss
        for (k in keys + "variant") assertTrue("@@$k@@" in scss, "adwaita.scss lacks @@$k@@")
        assertTrue(scss.contains("resource:///org/gtk/libgtk/theme/Adwaita/assets/") && !scss.contains("url(\"assets/"))
        assertTrue(scss.contains("SPDX-License-Identifier: LGPL-2.1-or-later"))
    }

    @Test fun panelLayoutsAreShippedAsDataAndUseTheRightPositionStrings() {
        for (o in cat.area("panel")!!.options) {
            val f = o.files.single()
            assertTrue(f.dest.startsWith("/opt/androkern/share/looks/panel/"), f.dest)
            assertEquals(f.dest.substringAfterLast('/'), o.recipe["layout"])
            val lines = f.content.lines().filter { it.isNotBlank() && !it.startsWith("#") }
            assertTrue(lines.any { it.startsWith("/panels|a|int:") } && lines.any { "/plugin-ids|a|int:" in it }, o.id)
            for (l in lines) assertEquals(3, l.split('|').size, "${o.id}: $l")
            // xfce4-panel 4.20.4: p=6 is the top edge, p=8 and p=10 the bottom (docs/XFCE-THEMES.md 13.4)
            assertTrue(lines.filter { it.endsWith("/position|string|p=6;x=0;y=0") || it.endsWith("/position|string|p=8;x=0;y=0") || it.endsWith("/position|string|p=10;x=0;y=0") }.isNotEmpty(), o.id)
            assertTrue(lines.any { "/autohide-behavior|uint|0" in it }, "${o.id}: nothing may hide the panel (it reserves its strip)")
        }
        assertTrue(cat.option("panel", "classic-top")!!.files.single().content.contains("position|string|p=6"))
        assertTrue(cat.option("panel", "bottom-bar")!!.files.single().content.contains("position|string|p=8"))
    }

    @Test fun chromePresetsOnlyPromiseWhatTheCompositorDraws() {
        val ok = setOf("button.side", "button.order", "button.style", "stripe", "radius", "shadow", "border.width", "title.height.touch", "button.size.touch", "grab.touch", "title.height.pointer", "button.size.pointer", "title.text.align", "button.circle.close", "button.circle.min", "button.circle.max", "focus.ring.width")
        for (o in cat.area("chrome")!!.options) {
            for (k in o.recipe.keys) assertTrue(k.removePrefix("chrome.") in ok, "${o.ref} sets $k, which the engine does not know")
            assertTrue(o.recipe["chrome.button.style"] in setOf("square", "flat", "outline", "circle"), o.id)
            // no promise of blurred shadows, real title text or rounded windows in the user-facing text
            val text = (o.title + " " + o.note).lowercase()
            assertTrue("blur" !in text && "rounded window" !in text, "${o.id}: $text")
        }
        val mac = cat.option("chrome", "mac")!!
        assertEquals("left", mac.recipe["chrome.button.side"]); assertTrue("not drawn yet" in mac.note)
    }

    @Test fun everyReferenceBetweenOptionsResolves() {
        for (o in cat.allOptions) for (r in o.requires + o.conflicts + o.suggests) assertNotNull(cat.option(r), "${o.ref} -> $r")
    }

    @Test fun recipeValuesCannotCarryShellSyntax() {
        for (o in cat.allOptions) for ((k, v) in o.recipe) assertTrue(v.none { it in "'\"`$\\" || it.code < 32 }, "${o.ref} r.$k=$v")
    }

    // --- the parser refuses what it must --------------------------------------------------------------------------------

    private fun broken(path: String, add: String) = assertFailsWith<CatalogException>("not rejected: $add") { parse { p, t -> if (p == path) t + "\n$add\n" else t } }

    @Test fun aBadOptionIsRejectedAsAWhole() {
        broken("looks/icons/papirus.conf", "package=Bad Name")
        broken("looks/icons/papirus.conf", "download=http://example.org/x.tar.xz|${"a".repeat(64)}|10|/usr/share/icons")
        broken("looks/icons/papirus.conf", "download=https://example.org/x.tar.xz|nothex|10|/usr/share/icons")
        broken("looks/icons/papirus.conf", "download=https://example.org/x.zip|${"a".repeat(64)}|10|/usr/share/icons")
        broken("looks/icons/papirus.conf", "download=https://example.org/x.tar.xz|${"a".repeat(64)}|10|/etc")
        broken("looks/icons/papirus.conf", "file=looks/data/adwaita.scss|/etc/passwd|644")
        broken("looks/icons/papirus.conf", "file=../x|/opt/androkern/share/looks/x|644")
        broken("looks/icons/papirus.conf", "r.theme=a'b")
        broken("looks/icons/papirus.conf", "r.theme=\$(id)")
        broken("looks/icons/papirus.conf", "swatch=red")
        broken("looks/icons/papirus.conf", "forces.appearance=purple")
        broken("looks/icons/papirus.conf", "requires=nowhere:none")
        broken("looks/icons/papirus.conf", "conflicts=bad")
        broken("looks/icons/papirus.conf", "accent=sometimes")
    }

    @Test fun aWrongAreaIdOrDefaultIsRejected() {
        assertFailsWith<CatalogException> { parse { p, t -> if (p == "looks/icons/index.conf") t.replace("default=adwaita", "default=ghost") else t } }
        assertFailsWith<CatalogException> { parse { p, t -> if (p == "looks/icons/papirus.conf") t.replace("id=papirus", "id=other") else t } }
        assertFailsWith<CatalogException> { parse { p, t -> if (p == "looks/icons/papirus.conf") t.replace("area=icons", "area=gtk") else t } }
        assertFailsWith<CatalogException> { parse { p, t -> if (p == "looks/accents.conf") "accent=x|X|nothex|blue\n" else t } }
    }

    @Test fun dataFilesCoverEveryOptionConfAndThePanelLayouts() {
        val d = cat.dataFiles()
        for (o in cat.allOptions) assertEquals(o.rawConf, d[o.guestConf], o.ref.toString())
        assertTrue("/opt/androkern/share/looks/adwaita.scss" in d && "/opt/androkern/share/looks/panel/bottom-bar.panel" in d)
        assertTrue(d.values.sumOf { it.length } < 700_000, "the synced data is meant to be a few hundred kB of text")
    }
}
