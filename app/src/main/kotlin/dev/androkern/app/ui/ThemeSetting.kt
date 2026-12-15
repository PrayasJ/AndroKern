package dev.androkern.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore

/** Appearance choice. Dark is the default whatever Android's setting is; [SYSTEM] follows it. [key] is stored in the state file. */
enum class ThemeSetting(val key: String, val label: String) {
    DARK("dark", "Dark"), LIGHT("light", "Light"), SYSTEM("system", "Follow system");

    /** Whether the app should draw dark, given Android's current setting. */
    fun isDark(systemDark: Boolean): Boolean = when (this) { DARK -> true; LIGHT -> false; SYSTEM -> systemDark }

    companion object {
        /** Anything unknown (a newer build's value, a corrupt entry) means the default, Dark: never an error. */
        fun fromKey(key: String?): ThemeSetting = values().firstOrNull { it.key == key } ?: DARK
        const val KEY = "app.theme"
    }
}

/** Holds the current theme choice (observable by Compose) and persists changes (`app.theme`). The change applies at once. */
class ThemeController(private val store: StateStore?) {
    constructor(layout: Layout) : this(StateStore(layout))

    var setting: ThemeSetting by mutableStateOf(load())
        private set

    private fun load(): ThemeSetting = try { ThemeSetting.fromKey(store?.load()?.get(ThemeSetting.KEY)) } catch (_: Exception) { ThemeSetting.DARK }

    fun set(v: ThemeSetting) {
        setting = v
        try { store?.update { it.with(ThemeSetting.KEY, if (v == ThemeSetting.DARK) null else v.key) } } catch (_: Exception) { /* the choice still applies for this run */ }
    }
}

val LocalThemeController = staticCompositionLocalOf { ThemeController(null as StateStore?) }
