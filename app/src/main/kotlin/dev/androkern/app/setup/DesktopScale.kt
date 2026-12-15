package dev.androkern.app.setup

import dev.androkern.installer.Layout
import dev.androkern.installer.StateStore

/** The user's choice for the desktop scale. [key] is what is stored in the state file. */
enum class ScaleSetting(val key: String, val label: String, val fixed: Double?) {
    AUTO("auto", "Auto", null), X1("1", "1x", 1.0), X2("2", "2x", 2.0), X3("3", "3x", 3.0);

    companion object {
        /** Anything unknown (a newer build's value, a corrupt entry) means Auto: never an error. */
        fun fromKey(key: String?): ScaleSetting = values().firstOrNull { it.key == key } ?: AUTO
    }
}

/** Pure logic for the desktop scale: no Android, so it is unit tested on the host. */
object DesktopScale {
    /** Auto follows the device density (density / 160 in quarter steps), the scale the desktop was sharp at before the setting existed. */
    fun auto(densityDpi: Int): Double = (Math.round(densityDpi / 160.0 * 4) / 4.0).coerceIn(1.0, 3.0)

    fun resolve(setting: ScaleSetting, densityDpi: Int): Double = setting.fixed ?: auto(densityDpi)

    /** The size apps see: the physical size divided by the scale (what the desktop looks like in "pixels"). */
    fun logicalSize(widthPx: Int, heightPx: Int, scale: Double): Pair<Int, Int> =
        Math.round(widthPx / scale).toInt() to Math.round(heightPx / scale).toInt()

    /** "1440 x 920". */
    fun logicalLabel(widthPx: Int, heightPx: Int, scale: Double): String =
        logicalSize(widthPx, heightPx, scale).let { "${it.first} x ${it.second}" }

    /** The value passed to the session as ANDROKERN_SCALE: "2" for whole numbers, "2.5" otherwise (the script treats 1 and 1.0 alike). */
    fun env(scale: Double): String = if (scale == Math.rint(scale)) scale.toInt().toString() else scale.toString()
}

/** The persisted setting (`desktop.scale` in the state file). It applies the next time the desktop starts. */
class DesktopSettings(private val store: StateStore) {
    constructor(layout: Layout) : this(StateStore(layout))

    var scale: ScaleSetting
        get() = ScaleSetting.fromKey(store.load().get(KEY))
        set(v) { store.update { it.with(KEY, if (v == ScaleSetting.AUTO) null else v.key) } }

    companion object { const val KEY = "desktop.scale" }
}
