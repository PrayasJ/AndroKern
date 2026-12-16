package dev.androkern.app.setup.look

import dev.androkern.app.setup.look.LookArea.*
import dev.androkern.installer.catalog.AccentMode
import dev.androkern.installer.catalog.LiveMode
import dev.androkern.installer.catalog.LookCatalog
import dev.androkern.installer.look.LookChrome
import dev.androkern.installer.look.LookSelection

/** The ranks that get the Popular pill (the engine catalog's `rank`, 1 = most popular; docs/LOOK-STUDIO-SPEC.md section 2). */
const val POPULAR_MAX_RANK = 3

/**
 * Everything the UI knows about options, built from the engine's catalog ([LookCatalog], `Catalog.looks`): titles, notes, swatches, ranks, sizes,
 * live mode, forced appearance. The UI keeps no copy of it, so a new option in `catalog/looks/` shows up here without a code change.
 * Option ids are `area.key` (`gtk.orchis`, `font.inter`).
 */
class LookData(val catalog: LookCatalog) {
    val options: Map<LookArea, List<LookOption>> = LookArea.values().associateWith { a ->
        val ca = catalog.area(a.spec) ?: return@associateWith emptyList<LookOption>()
        ca.options.map { o ->
            LookOption(
                id(a, o.id), a, o.title, o.note, o.swatch.map { 0xFF000000L or it.removePrefix("#").toLong(16) },
                o.rank, o.rank <= POPULAR_MAX_RANK, ca.live == LiveMode.LIVE, chromeLine(o.recipe), Size(o.downloadMb, o.diskMb), o.needsInstall,
                o.forcesAppearance, o.accentMode == AccentMode.FIXED, o.licence,
            )
        }
    }
    private val byId: Map<String, LookOption> = options.values.flatten().associateBy { it.id }

    val accents: List<AccentChoice> = catalog.accents.map { AccentChoice(it.id, it.name, it.hex) }
    val defaultAccent: String get() = catalog.defaultAccent

    /** Area defaults (spec section 8): the AndroKern look. Only areas the catalog has. */
    val defaults: Map<LookArea, String> = LookArea.values().mapNotNull { a -> catalog.area(a.spec)?.let { a to id(a, it.default) } }.toMap()

    fun option(id: String): LookOption? = byId[id]
    fun options(area: LookArea): List<LookOption> = options[area].orEmpty()
    fun has(area: LookArea): Boolean = options(area).isNotEmpty()

    val presets: List<LookPreset> = LookPresets.all

    /** The preset's choices with the options that exist in this catalog, alternatives resolved, everything missing left out. */
    fun resolve(p: LookPreset): Map<LookArea, String> = p.choices.mapNotNull { (a, v) ->
        v.split('|').map { id(a, it) }.firstOrNull { byId.containsKey(it) }?.let { a to it }
    }.toMap()
    fun preset(id: String): LookPreset? = presets.firstOrNull { it.id == id }

    // ---------- rules ----------

    /** Widget themes that exist in one variant only: they pull Appearance with them. */
    fun forcedAppearance(widgetsId: String?): String? = widgetsId?.let { byId[it]?.forcesAppearance }
    fun accentEnabled(widgetsId: String?): Boolean = widgetsId?.let { byId[it]?.accentFixed } != true

    /** Soft advice (never blocks), shown under the area when the combination is unusual. */
    fun hint(area: LookArea, optionId: String, choices: Map<LookArea, String>): String? = when {
        area == PANEL && optionId == id(PANEL, "top-bar-dock") && choices[ICONS] != id(ICONS, "elementary") && has(ICONS) && byId.containsKey(id(ICONS, "elementary")) -> "The dock looks best with elementary icons."
        area == PANEL && optionId == id(PANEL, "taskbar-centered") && choices[WINDOWS] == id(WINDOWS, "mac") -> "The taskbar fits windows with buttons on the right better."
        area == WIDGETS && optionId == id(WIDGETS, "high-contrast") -> "Large text and a large cursor suit high contrast."
        else -> null
    }

    // ---------- chrome ----------

    /** The selection as the engine's own type (spec section 3), used for the chrome text. */
    fun selection(choices: Map<LookArea, String>, accentHex: String, touch: PanelSize, textSize: Int, cursorSize: Int): LookSelection =
        LookSelection(
            options = choices.mapNotNull { (a, id) -> byId[id]?.let { a.spec to it.key } }.toMap(),
            accent = accentHex, touch = touch.name,
            fontSize = textSize.takeIf { it != 11 }, monoSize = textSize.takeIf { it != 11 }, cursorSize = cursorSize.takeIf { it != 32 },
        )

    /** The `chrome.v1` text (docs/PHASE9-CHROME.md) for the choices: what `DesktopHost.setChromeTheme` is given for the live preview. */
    fun chromeText(choices: Map<LookArea, String>, accentHex: String, touch: PanelSize, textSize: Int, cursorSize: Int, systemDark: Boolean): String =
        LookChrome.text(catalog, selection(choices, accentHex, touch, textSize, cursorSize), systemDark)

    companion object {
        fun id(area: LookArea, key: String) = "${area.spec}.$key"

        /** "Buttons left \u00b7 corners 10 \u00b7 shadow 24" from the preset's `chrome.*` recipe keys; null when it has none. */
        fun chromeLine(recipe: Map<String, String>): String? {
            if (recipe.keys.none { it.startsWith("chrome.") }) return null
            val side = recipe["chrome.button.side"] ?: "right"
            val radius = recipe["chrome.radius"] ?: "0"
            val shadow = recipe["chrome.shadow"] ?: "0"
            val style = recipe["chrome.button.style"]?.let { " \u00b7 $it buttons" } ?: ""
            return "Buttons $side$style \u00b7 corners $radius \u00b7 " + if (shadow == "0") "no shadow" else "shadow $shadow"
        }
    }
}

/**
 * The ten looks of docs/XFCE-THEMES.md section 6 and docs/LOOK-OPTIONS.md section 12 as shortcuts, written with engine ids. A value may list
 * alternatives with `|` for options the catalog may not have yet; the first that exists is used and an area with none is left alone.
 */
object LookPresets {
    private fun p(id: String, name: String, tag: String, look: String, accent: String = "#3DDC97", touch: PanelSize = PanelSize.M, text: Int = 11, cursor: Int = 32,
                 app: String, gtk: String, icons: String = "adwaita", font: String = "inter", mono: String = "jetbrains-mono", panel: String,
                 chrome: String, wall: String, term: String) =
        LookPreset(id, name, tag, look, mapOf(
            APPEARANCE to app, WIDGETS to gtk, ICONS to icons, CURSOR to "adwaita", FONTS to font, MONO to mono, PANEL to panel, WINDOWS to chrome,
            WALLPAPER to wall, TERMINAL to term,
        ), accent, touch, text, cursor)

    val all = listOf(
        p("androkern-dark", "AndroKern Dark", "Our palette, dark", "androkern-dark", app = "dark", gtk = "androkern", panel = "bottom-bar", chrome = "androkern", wall = "androkern", term = "androkern"),
        p("androkern-light", "AndroKern Light", "Our palette, light", "androkern-light", accent = "#0B7A52", app = "light", gtk = "androkern", panel = "bottom-bar", chrome = "androkern", wall = "androkern-light|androkern", term = "androkern-light|androkern"),
        p("material", "Material", "Orchis, light", "material", accent = "#116DD7", app = "light", gtk = "orchis", font = "roboto", panel = "bottom-bar", chrome = "material|flat", wall = "material-wave|aurora", term = "github-light|solarized-light"),
        p("dock", "Dock", "Top bar and dock", "dock", accent = "#116DD7", app = "light", gtk = "orchis", icons = "elementary", panel = "top-bar-dock", chrome = "mac", wall = "sunrise|mint", term = "github-light|solarized-light"),
        p("taskbar", "Taskbar", "Start button and tray", "taskbar", accent = "#116DD7", app = "light", gtk = "arc", font = "open-sans", panel = "taskbar-centered", chrome = "windows", wall = "ocean|nord", term = "campbell|androkern"),
        p("nord", "Nord", "Cool developer blues", "nord", accent = "#88C0D0", app = "dark", gtk = "nord", panel = "bottom-bar", chrome = "androkern", wall = "nord", term = "nord"),
        p("mocha", "Mocha", "Catppuccin Mocha", "mocha", accent = "#CBA6F7", app = "dark", gtk = "catppuccin", panel = "bottom-bar", chrome = "androkern", wall = "mocha", term = "catppuccin-mocha"),
        p("classic", "Classic", "Greybird and Tango", "classic", accent = "#116DD7", app = "light", gtk = "greybird", icons = "tango", font = "dejavu-sans", mono = "dejavu-sans-mono", panel = "classic-top", chrome = "classic", wall = "slate|plain", term = "tango|solarized-light"),
        p("high-contrast", "High contrast", "Black, white, yellow", "high-contrast", accent = "#FFD600", touch = PanelSize.L, text = 13, cursor = 48, app = "dark", gtk = "high-contrast", panel = "bottom-bar", chrome = "high-contrast", wall = "solid-dark|plain", term = "androkern"),
        p("tablet-xl", "Tablet XL", "Big touch targets", "tablet-xl", touch = PanelSize.L, text = 13, cursor = 48, app = "dark", gtk = "androkern", panel = "tablet-xl|bottom-bar", chrome = "tablet-xl|large-touch", wall = "slate|androkern", term = "androkern"),
    )
}
