package dev.androkern.app.setup.look

import dev.androkern.app.setup.look.LookArea.*

/**
 * The options per area, the presets and the dependency rules of the Look Studio, from docs/XFCE-THEMES.md (sections 2, 6, 10).
 * Sizes are installed MB from packages.debian.org. Option ids are `area.key` (unique across areas). Everything here is data and
 * pure functions, so it is covered by host tests; when docs/LOOK-STUDIO-SPEC.md fixes other ids the table below is the one place to map.
 */
object LookCatalog {
    /** Packs the desktop add-on (v14, docs/LOOK-STUDIO-SPEC.md section 9) already installs: Noto, DejaVu, Inter, JetBrains Mono, Tango and Adwaita icons; overlays ship inside the app. */
    val BASE_PACKS = setOf("noto", "dejavu", "tango", "adwaita", "inter", "jetbrains", "legacy")

    val packs: Map<String, Pack> = listOf(
        Pack("noto", "Noto Sans", 0), Pack("dejavu", "DejaVu", 0), Pack("tango", "Tango icons", 0), Pack("adwaita", "Adwaita", 0),
        Pack("inter", "Inter", 21), Pack("jetbrains", "JetBrains Mono", 8), Pack("legacy", "Adwaita legacy icons", 3),
        Pack("gtk-extra", "GTK theme engines", 2), Pack("orchis", "Orchis", 13), Pack("arc", "Arc", 8), Pack("greybird", "Greybird", 5),
        Pack("elementary", "elementary icons", 35), Pack("papirus", "Papirus icons", 187), Pack("dmz", "DMZ cursors", 4),
        Pack("roboto", "Roboto", 6), Pack("open-sans", "Open Sans", 3),
    ).associateBy { it.id }

    fun id(area: LookArea, key: String) = "${area.spec}.$key"

    private fun o(area: LookArea, key: String, name: String, character: String, swatch: List<Long>, packs: List<String> = emptyList(),
                  popular: Boolean = false, live: Boolean = area.restartNote.not(), chrome: String? = null) =
        LookOption(id(area, key), area, name, character, swatch, packs, popular, live, chrome)

    val options: Map<LookArea, List<LookOption>> = mapOf(
        APPEARANCE to listOf(
            o(APPEARANCE, "dark", "Dark", "Easy on the eyes. The default.", listOf(0xFF151A21, 0xFF1C232C, 0xFFE6EDF3, 0xFF3DDC97), popular = true),
            o(APPEARANCE, "light", "Light", "Bright and crisp for daytime.", listOf(0xFFF4F6F8, 0xFFFFFFFF, 0xFF14202B, 0xFF0B7A52), popular = true),
            o(APPEARANCE, "auto", "Automatic", "Follows the app and the time of day.", listOf(0xFF151A21, 0xFFF4F6F8, 0xFF3DDC97)),
        ),
        WIDGETS to listOf(
            o(WIDGETS, "androkern", "AndroKern", "Our own palette: calm, green accent.", listOf(0xFF151A21, 0xFF1C232C, 0xFFE6EDF3, 0xFF3DDC97), popular = true),
            o(WIDGETS, "orchis", "Orchis", "Material Design: rounded and airy.", listOf(0xFFFAFAFA, 0xFFFFFFFF, 0xFF202124, 0xFF1A73E8), listOf("orchis", "gtk-extra"), popular = true),
            o(WIDGETS, "arc", "Arc", "Flat and familiar, Windows-like.", listOf(0xFFF3F3F3, 0xFFFFFFFF, 0xFF1A1A1A, 0xFF0067C0), listOf("arc", "gtk-extra")),
            o(WIDGETS, "greybird", "Greybird", "The classic Xfce look.", listOf(0xFFEDECEB, 0xFF3A3A3A, 0xFF3C3C3C, 0xFF3498DB), listOf("greybird")),
            o(WIDGETS, "nord", "Nord", "Cool blues for long coding nights.", listOf(0xFF2E3440, 0xFF3B4252, 0xFFD8DEE9, 0xFF88C0D0), popular = true),
            o(WIDGETS, "catppuccin", "Catppuccin", "Mocha: soft purples on warm dark.", listOf(0xFF1E1E2E, 0xFF181825, 0xFFCDD6F4, 0xFFCBA6F7), popular = true),
            o(WIDGETS, "dracula", "Dracula", "Vivid purple and pink on charcoal.", listOf(0xFF282A36, 0xFF44475A, 0xFFF8F8F2, 0xFFBD93F9)),
            o(WIDGETS, "gruvbox", "Gruvbox", "Warm retro browns and ambers.", listOf(0xFF282828, 0xFF3C3836, 0xFFEBDBB2, 0xFFFABD2F)),
            o(WIDGETS, "adwaita", "Adwaita", "Stock GNOME look, no extras.", listOf(0xFFFAFAFA, 0xFFFFFFFF, 0xFF2E3436, 0xFF3584E4)),
            o(WIDGETS, "high-contrast", "High contrast", "Black, white and yellow. Easiest to read.", listOf(0xFF000000, 0xFFFFFFFF, 0xFFFFD600)),
        ),
        ICONS to listOf(
            o(ICONS, "adwaita", "Adwaita", "Clean line icons from GNOME.", listOf(0xFF3584E4, 0xFF33D17A, 0xFFF6D32D, 0xFFE01B24), popular = true),
            o(ICONS, "adwaita-full", "Adwaita + colour", "Adwaita with the older full-colour icons as a fallback.", listOf(0xFF3584E4, 0xFF33D17A, 0xFFF6D32D, 0xFFFF7800), listOf("legacy")),
            o(ICONS, "elementary", "elementary", "Soft, modern and Mac-like.", listOf(0xFF64BAFF, 0xFF9BDB4D, 0xFFF9C440, 0xFFED5353), listOf("elementary"), popular = true),
            o(ICONS, "tango", "Tango", "The classic Xfce set. Already installed.", listOf(0xFF3465A4, 0xFF73D216, 0xFFEDD400, 0xFFCC0000)),
            o(ICONS, "papirus", "Papirus", "Beautiful and complete, but large.", listOf(0xFF4285F4, 0xFF0F9D58, 0xFFF4B400, 0xFFDB4437), listOf("papirus")),
        ),
        CURSOR to listOf(
            o(CURSOR, "adwaita", "Adwaita", "The standard pointer.", listOf(0xFFFFFFFF, 0xFF000000), popular = true),
            o(CURSOR, "adwaita-xl", "Adwaita, large", "The same pointer, bigger for touch and low vision.", listOf(0xFFFFFFFF, 0xFF000000, 0xFF3DDC97)),
            o(CURSOR, "dmz-white", "DMZ white", "A slim white pointer.", listOf(0xFFFFFFFF, 0xFF444444), listOf("dmz")),
            o(CURSOR, "dmz-black", "DMZ black", "A slim black pointer.", listOf(0xFF000000, 0xFFDDDDDD), listOf("dmz")),
        ),
        FONTS to listOf(
            o(FONTS, "inter", "Inter + JetBrains Mono", "Our own pair: sharp UI text, coder-friendly mono.", listOf(0xFFE6EDF3, 0xFF98A4B3, 0xFF3DDC97), listOf("inter", "jetbrains"), popular = true),
            o(FONTS, "noto", "Noto Sans", "Wide language coverage. Already installed.", listOf(0xFFE6EDF3, 0xFF98A4B3)),
            o(FONTS, "roboto", "Roboto", "Material Design text.", listOf(0xFFE6EDF3, 0xFF98A4B3, 0xFF1A73E8), listOf("roboto", "jetbrains")),
            o(FONTS, "open-sans", "Open Sans", "Friendly, Windows-like text.", listOf(0xFFE6EDF3, 0xFF98A4B3, 0xFF0067C0), listOf("open-sans", "jetbrains")),
            o(FONTS, "dejavu", "DejaVu", "The classic Xfce font. Already installed.", listOf(0xFFE6EDF3, 0xFF98A4B3)),
            o(FONTS, "inter-xl", "Inter, large", "Inter at 13 pt: easier to read on a phone.", listOf(0xFFE6EDF3, 0xFF98A4B3, 0xFFFFD600), listOf("inter", "jetbrains")),
        ),
        PANEL to listOf(
            o(PANEL, "bar", "Bar", "One bar along the bottom.", listOf(0xFF151A21, 0xFF3DDC97, 0xFFE6EDF3), popular = true),
            o(PANEL, "dock", "Dock", "Top bar and a centred dock, Mac-like.", listOf(0xFFF5F5F7, 0xFF0A84FF, 0xFF1D1D1F), popular = true),
            o(PANEL, "taskbar", "Taskbar", "Start button, tray and clock, Windows-like.", listOf(0xFFF3F3F3, 0xFF0067C0, 0xFF1A1A1A), popular = true),
            o(PANEL, "classic", "Classic top", "A bar along the top, old-school Xfce.", listOf(0xFF3A3A3A, 0xFF3498DB, 0xFFEDECEB)),
        ),
        WINDOWS to listOf(
            o(WINDOWS, "rounded", "Rounded", "Soft corners, buttons on the right.", listOf(0xFF1C232C, 0xFF3DDC97, 0xFFFFB454, 0xFFFF8A80), popular = true, chrome = "Buttons right · corners 12 · soft shadow"),
            o(WINDOWS, "mac", "Mac-like", "Round buttons on the left.", listOf(0xFFF5F5F7, 0xFFFF5F57, 0xFFFEBC2E, 0xFF28C840), popular = true, chrome = "Buttons left · corners 10 · soft shadow"),
            o(WINDOWS, "flat", "Flat", "Square-ish and light, Material-like.", listOf(0xFFFFFFFF, 0xFF1A73E8, 0xFF202124), chrome = "Buttons right · corners 4 · thin shadow"),
            o(WINDOWS, "windows", "Windows-like", "Square buttons on the right.", listOf(0xFFFFFFFF, 0xFF0067C0, 0xFF1A1A1A), chrome = "Buttons right \u00b7 corners 6 \u00b7 thin shadow"),
            o(WINDOWS, "classic", "Classic", "Sharp corners, no shadow.", listOf(0xFFEDECEB, 0xFF3498DB, 0xFF3C3C3C), chrome = "Buttons right · corners 0 · no shadow"),
            o(WINDOWS, "sharp", "Bold outline", "Thick borders and big buttons.", listOf(0xFF000000, 0xFFFFFFFF, 0xFFFFD600), chrome = "Buttons right · corners 0 · thick border"),
        ),
        WALLPAPER to listOf(
            o(WALLPAPER, "androkern-hex", "AndroKern", "Quiet hexagons in green.", listOf(0xFF0E1116, 0xFF13241F, 0xFF3DDC97), popular = true),
            o(WALLPAPER, "aurora", "Aurora", "Nord-blue glow.", listOf(0xFF2E3440, 0xFF5E81AC, 0xFF88C0D0), popular = true),
            o(WALLPAPER, "mocha-dusk", "Dusk", "Mocha purples fading to dark.", listOf(0xFF1E1E2E, 0xFF45475A, 0xFFCBA6F7)),
            o(WALLPAPER, "material-blue", "Material blue", "Light and cheerful.", listOf(0xFFFAFAFA, 0xFF8AB4F8, 0xFF1A73E8)),
            o(WALLPAPER, "dock-wave", "Wave", "Soft light waves.", listOf(0xFFF5F5F7, 0xFFBFD7FF, 0xFF0A84FF)),
            o(WALLPAPER, "classic-blue", "Xfce blue", "The classic blue.", listOf(0xFF3498DB, 0xFF2C6E9E)),
            o(WALLPAPER, "plain-dark", "Plain dark", "One calm colour.", listOf(0xFF151A21)),
            o(WALLPAPER, "plain-light", "Plain light", "One calm colour.", listOf(0xFFF3F3F3)),
        ),
        TERMINAL to listOf(
            o(TERMINAL, "androkern", "AndroKern", "Our dark scheme.", listOf(0xFF151A21, 0xFFE6EDF3, 0xFF3DDC97, 0xFFFFB454, 0xFF6CB6FF), popular = true),
            o(TERMINAL, "nord", "Nord", "Cool blues.", listOf(0xFF2E3440, 0xFFD8DEE9, 0xFF88C0D0, 0xFFEBCB8B, 0xFF81A1C1), popular = true),
            o(TERMINAL, "catppuccin-mocha", "Catppuccin Mocha", "Soft pastel on dark.", listOf(0xFF1E1E2E, 0xFFCDD6F4, 0xFFCBA6F7, 0xFFF9E2AF, 0xFF89B4FA), popular = true),
            o(TERMINAL, "catppuccin-latte", "Catppuccin Latte", "Soft pastel on light.", listOf(0xFFEFF1F5, 0xFF4C4F69, 0xFF8839EF, 0xFFDF8E1D, 0xFF1E66F5)),
            o(TERMINAL, "dracula", "Dracula", "Vivid colours on charcoal.", listOf(0xFF282A36, 0xFFF8F8F2, 0xFFBD93F9, 0xFFF1FA8C, 0xFF8BE9FD)),
            o(TERMINAL, "gruvbox-dark", "Gruvbox", "Warm retro colours.", listOf(0xFF282828, 0xFFEBDBB2, 0xFFFABD2F, 0xFFB8BB26, 0xFF83A598)),
            o(TERMINAL, "solarized-dark", "Solarized dark", "Low-contrast classic.", listOf(0xFF002B36, 0xFF839496, 0xFFB58900, 0xFF268BD2)),
            o(TERMINAL, "solarized-light", "Solarized light", "Low-contrast classic, light.", listOf(0xFFFDF6E3, 0xFF657B83, 0xFFB58900, 0xFF268BD2)),
        ),
        APPS to emptyList(),
    )

    private val byId: Map<String, LookOption> = options.values.flatten().associateBy { it.id }
    fun option(id: String): LookOption? = byId[id]
    fun options(area: LookArea): List<LookOption> = options[area].orEmpty()

    val accents = listOf(
        Accent("green", "Green", 0xFF3DDC97), Accent("blue", "Blue", 0xFF6CB6FF), Accent("purple", "Purple", 0xFFD2A8FF),
        Accent("amber", "Amber", 0xFFFFB454), Accent("pink", "Pink", 0xFFFF8FB8), Accent("teal", "Teal", 0xFF56D4DD),
    )

    private fun c(a: LookArea, k: String) = id(a, k)

    /** What "Reset to defaults" and "Skip" mean: the AndroKern look of the spec (section 8). Needs only the add-on core, so it works offline. */
    val defaults: Map<LookArea, String> = mapOf(
        APPEARANCE to c(APPEARANCE, "dark"), WIDGETS to c(WIDGETS, "androkern"), ICONS to c(ICONS, "adwaita"), CURSOR to c(CURSOR, "adwaita"),
        FONTS to c(FONTS, "inter"), PANEL to c(PANEL, "bar"), WINDOWS to c(WINDOWS, "rounded"), WALLPAPER to c(WALLPAPER, "androkern-hex"),
        TERMINAL to c(TERMINAL, "androkern"),
    )
    const val DEFAULT_ACCENT = "green"
    val DEFAULT_PANEL_SIZE = PanelSize.M

    private fun preset(id: String, name: String, tag: String, look: String, accent: String = "green", size: PanelSize = PanelSize.M,
                       app: String, w: String, i: String, cu: String, f: String, p: String, win: String, wp: String, t: String) =
        LookPreset(id, name, tag, look, mapOf(
            APPEARANCE to c(APPEARANCE, app), WIDGETS to c(WIDGETS, w), ICONS to c(ICONS, i), CURSOR to c(CURSOR, cu), FONTS to c(FONTS, f),
            PANEL to c(PANEL, p), WINDOWS to c(WINDOWS, win), WALLPAPER to c(WALLPAPER, wp), TERMINAL to c(TERMINAL, t),
        ), accent, size)

    /** The ten looks of docs/XFCE-THEMES.md section 6, as shortcuts. */
    val presets = listOf(
        preset("androkern-dark", "AndroKern Dark", "Our palette, dark", "androkern-dark", app = "dark", w = "androkern", i = "adwaita", cu = "adwaita", f = "inter", p = "bar", win = "rounded", wp = "androkern-hex", t = "androkern"),
        preset("androkern-light", "AndroKern Light", "Our palette, light", "androkern-light", app = "light", w = "androkern", i = "adwaita", cu = "adwaita", f = "inter", p = "bar", win = "rounded", wp = "plain-light", t = "catppuccin-latte"),
        preset("material", "Material", "Orchis, light", "material", app = "light", w = "orchis", i = "adwaita-full", cu = "adwaita", f = "roboto", p = "bar", win = "flat", wp = "material-blue", t = "catppuccin-latte"),
        preset("dock", "Dock", "Top bar and dock", "dock", app = "light", w = "orchis", i = "elementary", cu = "adwaita", f = "inter", p = "dock", win = "mac", wp = "dock-wave", t = "catppuccin-latte"),
        preset("taskbar", "Taskbar", "Start button and tray", "taskbar", size = PanelSize.S, app = "light", w = "arc", i = "adwaita-full", cu = "adwaita", f = "open-sans", p = "taskbar", win = "windows", wp = "plain-light", t = "solarized-light"),
        preset("nord", "Nord", "Cool developer blues", "nord", app = "dark", w = "nord", i = "adwaita-full", cu = "adwaita", f = "inter", p = "bar", win = "rounded", wp = "aurora", t = "nord"),
        preset("mocha", "Mocha", "Catppuccin Mocha", "mocha", app = "dark", w = "catppuccin", i = "adwaita-full", cu = "adwaita", f = "inter", p = "bar", win = "rounded", wp = "mocha-dusk", t = "catppuccin-mocha"),
        preset("classic", "Classic", "Greybird and Tango", "classic", app = "light", w = "greybird", i = "tango", cu = "adwaita", f = "dejavu", p = "classic", win = "classic", wp = "classic-blue", t = "solarized-light"),
        preset("high-contrast", "High contrast", "Black, white, yellow", "high-contrast", size = PanelSize.L, app = "dark", w = "high-contrast", i = "adwaita", cu = "adwaita-xl", f = "inter-xl", p = "bar", win = "sharp", wp = "plain-dark", t = "androkern"),
        preset("tablet-xl", "Tablet XL", "Big touch targets", "tablet-xl", size = PanelSize.L, app = "dark", w = "androkern", i = "adwaita", cu = "adwaita-xl", f = "inter-xl", p = "bar", win = "rounded", wp = "androkern-hex", t = "androkern"),
    )
    fun preset(id: String): LookPreset? = presets.firstOrNull { it.id == id }

    // ---------- rules ----------

    /** Widget themes with one fixed (dark) palette: they ignore Light and Automatic. */
    val FIXED_DARK_WIDGETS = setOf(c(WIDGETS, "nord"), c(WIDGETS, "catppuccin"), c(WIDGETS, "dracula"), c(WIDGETS, "gruvbox"), c(WIDGETS, "high-contrast"))
    /** Widget themes that take the accent colour. */
    val ACCENT_WIDGETS = setOf(c(WIDGETS, "androkern"))

    fun accentEnabled(widgets: String?) = widgets in ACCENT_WIDGETS
    fun lightAllowed(widgets: String?) = widgets !in FIXED_DARK_WIDGETS

    /** Soft advice (never blocks): shown under the card or panel when the combination is unusual. */
    fun hint(area: LookArea, optionId: String, choices: Map<LookArea, String>): String? = when {
        area == PANEL && optionId == c(PANEL, "dock") && choices[ICONS] != c(ICONS, "elementary") -> "The dock looks best with elementary icons."
        area == PANEL && optionId == c(PANEL, "taskbar") && choices[WINDOWS] == c(WINDOWS, "mac") -> "The taskbar fits windows with buttons on the right better."
        area == WIDGETS && optionId == c(WIDGETS, "high-contrast") && choices[FONTS]?.let { it != c(FONTS, "inter-xl") } == true -> "Large Inter text suits high contrast."
        else -> null
    }

}

/** One value for the engine: an area id and an option id of docs/LOOK-STUDIO-SPEC.md, or a size key (`font.size`) with a number. */
data class SpecChoice(val area: String, val option: String)

/**
 * Maps UI option ids to the engine's (spec section 1 and 5). One UI choice can be several engine values (Fonts = `font` + `mono`)
 * and some carry sizes (`cursor.size`). The engine catalog stays the authority on which ids exist; an adapter in LookController
 * uses this table so the UI keeps its own copy and sizes can be replaced from `LookEngine.areas()` later.
 */
object LookSpecMap {
    private val fonts = mapOf(
        "inter" to ("inter" to "jetbrains-mono"), "noto" to ("noto-sans" to "dejavu-sans-mono"), "roboto" to ("roboto" to "jetbrains-mono"),
        "open-sans" to ("open-sans" to "jetbrains-mono"), "dejavu" to ("dejavu-sans" to "dejavu-sans-mono"), "inter-xl" to ("inter" to "jetbrains-mono"),
    )
    private val panel = mapOf("bar" to "bottom-bar", "dock" to "top-bar-dock", "taskbar" to "taskbar-centered", "classic" to "classic-top")

    fun choices(optionId: String): List<SpecChoice> {
        val o = LookCatalog.option(optionId) ?: return emptyList()
        val key = optionId.substringAfter('.')
        return when (o.area) {
            LookArea.FONTS -> fonts[key]?.let { (ui, mono) -> listOf(SpecChoice("font", ui), SpecChoice("mono", mono)) } ?: emptyList()
            LookArea.PANEL -> listOf(SpecChoice("panel", panel[key] ?: key))
            LookArea.WINDOWS -> listOf(SpecChoice("chrome", when (key) { "rounded" -> "androkern"; "sharp" -> "high-contrast"; else -> key }))
            LookArea.WALLPAPER -> listOf(SpecChoice("wallpaper", if (key == "androkern-hex") "androkern" else key))
            LookArea.ICONS -> listOf(SpecChoice("icons", if (key == "adwaita-full") "adwaita" else key))
            LookArea.CURSOR -> listOf(SpecChoice("cursor", key.removeSuffix("-xl")))
            LookArea.APPS -> emptyList()
            else -> listOf(SpecChoice(o.area.spec, key))
        }
    }

    /** Size values that go with a choice (`font.size`, `mono.size`, `cursor.size`), always set so switching back resets them. */
    fun sizes(optionId: String): Map<String, Int> {
        val o = LookCatalog.option(optionId) ?: return emptyMap()
        val key = optionId.substringAfter('.')
        return when (o.area) {
            LookArea.FONTS -> if (key == "inter-xl") mapOf("font.size" to 13, "mono.size" to 13) else mapOf("font.size" to 11, "mono.size" to 11)
            LookArea.CURSOR -> mapOf("cursor.size" to if (key.endsWith("-xl")) 48 else 32)
            else -> emptyMap()
        }
    }
}
