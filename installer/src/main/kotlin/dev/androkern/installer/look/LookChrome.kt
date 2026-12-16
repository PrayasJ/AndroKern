package dev.androkern.installer.look

import dev.androkern.installer.catalog.LookCatalog
import dev.androkern.installer.catalog.LookOption

/**
 * Builds the `chrome.v1` text for the compositor (docs/PHASE9-CHROME.md has the key list and what is drawn) from the selection: colours come from
 * the selected widget theme's palette (so a title bar and a GTK header bar look alike), geometry from the chrome preset, then the user's
 * overrides. Pure functions; unit tested.
 */
object LookChrome {
    /** Keys a user override may set (the compositor ignores unknown ones anyway, this keeps the state file tidy). */
    val OVERRIDABLE: Set<String> = setOf(
        "title.height.touch", "title.height.pointer", "grab.touch", "grab.pointer", "button.size.touch", "button.size.pointer",
        "button.side", "button.order", "button.style", "stripe", "radius", "shadow", "border.width", "focus.ring",
        "title.text.align", "title.text.size", "shadow.color",
    )
    private val VALUE = Regex("^[A-Za-z0-9#.,_ -]{0,64}$")

    fun validOverride(key: String, value: String): Boolean = key in OVERRIDABLE && VALUE.matches(value)

    fun palette(option: LookOption?, scheme: String): Map<String, String> {
        val raw = option?.recipe?.get("palette.$scheme") ?: return emptyMap()
        return raw.split(';').mapNotNull { e -> e.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    }

    /** Resolved light or dark: appearance, then the phone for `auto`, then a theme that only has one variant wins. */
    fun scheme(cat: LookCatalog, sel: LookSelection, systemDark: Boolean): String {
        val forced = cat.option("gtk", sel.choice(cat, "gtk"))?.forcesAppearance
        if (forced != null) return forced
        return when (sel.choice(cat, "appearance")) { "light" -> "light"; "auto" -> if (systemDark) "dark" else "light"; else -> "dark" }
    }

    /**
     * The accent in use for [scheme]: a catalog accent (chosen by either of its two hex values) gives its dark or light colour; a custom hex is nudged
     * until it reads at 4.5:1 on the theme's window colour; none chosen gives the widget theme's own default; a theme with a fixed accent ignores the choice.
     */
    fun accent(cat: LookCatalog, sel: LookSelection, scheme: String): String = resolveAccent(cat, sel, scheme) ?: ownAccent(cat, sel, scheme)

    private fun ownAccent(cat: LookCatalog, sel: LookSelection, scheme: String): String {
        val gtk = cat.option("gtk", sel.choice(cat, "gtk"))
        return (gtk?.recipe?.get("accent.default.$scheme") ?: cat.accents.first().let { if (scheme == "light") it.lightHex else it.hex }).uppercase()
    }

    /** The user's accent for [scheme], or null when none is chosen or the theme's accent is fixed (the guest then uses the theme's own). */
    fun resolveAccent(cat: LookCatalog, sel: LookSelection, scheme: String): String? {
        val chosen = sel.accent ?: return null
        val gtk = cat.option("gtk", sel.choice(cat, "gtk"))
        if (gtk?.accentMode == dev.androkern.installer.catalog.AccentMode.FIXED) return null
        cat.accents.firstOrNull { it.hex.equals(chosen, true) || it.lightHex.equals(chosen, true) }?.let { return (if (scheme == "light") it.lightHex else it.hex).uppercase() }
        val surface = palette(gtk, scheme)["bg_color"] ?: if (scheme == "dark") "#151A21" else "#F4F6F8"
        return ensureContrast(chosen.uppercase(), surface, 4.5)
    }

    private fun lum(h: String): Double {
        fun ch(i: Int): Double { val c = h.substring(1 + 2 * i, 3 + 2 * i).toInt(16) / 255.0; return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(0) + 0.7152 * ch(1) + 0.0722 * ch(2)
    }
    fun contrast(a: String, b: String): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    /** Moves [hex] toward white on dark surfaces and toward black on light ones, in 6 % steps, until it reaches [min]:1 against [surface]. */
    fun ensureContrast(hex: String, surface: String, min: Double): String {
        val toward = if (lum(surface) < 0.5) "#FFFFFF" else "#000000"
        var c = hex
        repeat(20) { if (contrast(c, surface) >= min) return c; c = mix(toward, c, 0.06) }
        return c
    }

    fun text(cat: LookCatalog, sel: LookSelection, systemDark: Boolean): String {
        val scheme = scheme(cat, sel, systemDark)
        val gtk = cat.option("gtk", sel.choice(cat, "gtk"))
        val pal = palette(gtk, scheme)
        val accent = accent(cat, sel, scheme)
        val preset = cat.option("chrome", sel.choice(cat, "chrome"))
        val kv = LinkedHashMap<String, String>()
        val dark = scheme == "dark"
        val bg = pal["bg_color"] ?: if (dark) "#151A21" else "#F4F6F8"
        val fg = pal["fg_color"] ?: if (dark) "#E6EDF3" else "#14202B"
        val hdr = pal["headerbar_color"] ?: if (dark) "#1C232C" else "#FFFFFF"
        val border = pal["borders_color"] ?: if (dark) "#2A3340" else "#D5DDE5"
        val err = pal["error_color"] ?: "#C7383D"
        kv["version"] = "1"
        kv["scheme"] = scheme
        kv["clear"] = if (dark) (pal["base_color"] ?: "#0E1116") else (pal["sidebar_bg_color"] ?: "#E9EDF1")
        kv["title.active"] = hdr
        kv["title.inactive"] = bg
        kv["title.border"] = border
        kv["title.text"] = fg
        kv["title.text.inactive"] = mix(fg, bg, 0.6)
        kv["title.text.size"] = "13"
        kv["title.text.align"] = "left"
        kv["title.height.touch"] = "52"; kv["title.height.pointer"] = "30"
        kv["grab.touch"] = "24"; kv["grab.pointer"] = "6"
        kv["button.size.touch"] = "44"; kv["button.size.pointer"] = "28"
        kv["button.side"] = "right"
        kv["button.order"] = "close,maximize,minimize,snap"
        kv["button.style"] = "square"
        kv["button.glyph"] = fg
        kv["button.close.bg"] = err
        kv["button.close.fg"] = onColor(err)
        kv["button.hover"] = fg + "1F"
        kv["button.circle.close"] = "#FF5F57"; kv["button.circle.min"] = "#FEBC2E"; kv["button.circle.max"] = "#28C840"
        kv["stripe"] = "app"
        kv["stripe.accent"] = accent
        kv["radius"] = "0"
        kv["border.width"] = "1"
        kv["shadow"] = "0"
        kv["shadow.color"] = if (dark) "#00000099" else "#00000052"
        kv["snap.preview"] = accent + "33"
        kv["switcher.scrim"] = "#000000B8"
        kv["switcher.card"] = hdr
        kv["switcher.card.active"] = accent
        // the preset's geometry and style
        preset?.recipe?.forEach { (k, v) -> if (k.startsWith("chrome.")) kv[k.removePrefix("chrome.")] = v }
        if (kv["focus.ring"] == "accent") kv["focus.ring"] = accent
        if (preset?.id == "high-contrast") kv["focus.ring"] = accent
        // the user's overrides win
        for ((k, v) in sel.chrome) if (validOverride(k, v)) kv[k] = v
        return kv.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" }
    }

    /** `left` or `right`, as the guest's `decoration=` argument (the GTK header bar buttons follow the title bar). */
    fun buttonSide(cat: LookCatalog, sel: LookSelection): String {
        val preset = cat.option("chrome", sel.choice(cat, "chrome"))
        return sel.chrome["button.side"]?.takeIf { it == "left" || it == "right" } ?: preset?.recipe?.get("chrome.button.side") ?: "right"
    }

    private fun rgb(h: String): IntArray = intArrayOf(h.substring(1, 3).toInt(16), h.substring(3, 5).toInt(16), h.substring(5, 7).toInt(16))
    private fun hex(c: IntArray) = "#%02X%02X%02X".format(c[0].coerceIn(0, 255), c[1].coerceIn(0, 255), c[2].coerceIn(0, 255))
    /** [a] mixed with [b]: ratio of [a]. */
    fun mix(a: String, b: String, ratio: Double): String {
        val x = rgb(a); val y = rgb(b)
        return hex(IntArray(3) { (x[it] * ratio + y[it] * (1 - ratio)).toInt() })
    }
    fun onColor(bg: String): String { val c = rgb(bg); return if ((299 * c[0] + 587 * c[1] + 114 * c[2]) / 1000 > 150) "#000000" else "#FFFFFF" }
}
