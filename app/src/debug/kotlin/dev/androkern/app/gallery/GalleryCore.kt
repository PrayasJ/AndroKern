package dev.androkern.app.gallery

import android.content.res.Configuration
import androidx.compose.runtime.Composable

/*
 * DEBUG-ONLY screen gallery (see docs/SCREEN-INVENTORY.md and scripts/gallery.sh). Nothing here ships in a release build and nothing
 * here touches real user data: every screen is drawn from fake, in-memory state on a sandbox data root under cache/gallery/sandbox.
 */

/** One size of the matrix, in dp. The app's own responsive logic reads LocalConfiguration (screenWidthDp/HeightDp), so that is what is faked. */
enum class GallerySize(val id: String, val wDp: Int, val hDp: Int, val label: String) {
    Phone("phone", 412, 915, "phone 412x915"),
    PhoneLand("phoneland", 915, 412, "phone landscape 915x412"),
    TabPort("tabport", 840, 1280, "tablet 840x1280"),
    TabLand("tabland", 1280, 840, "tablet landscape 1280x840"),
}

/** A size, a theme and a font scale. [id] is the string used in deep links and file names: `phone-dark-1.0`. */
data class GalleryConfig(val size: GallerySize, val dark: Boolean, val fontScale: Float) {
    val id: String get() = "${size.id}-${if (dark) "dark" else "light"}-${"%.1f".format(java.util.Locale.US, fontScale)}"
    val portrait: Boolean get() = size.hDp >= size.wDp

    companion object {
        val SCALES = listOf(1.0f, 1.3f)
        /** The full matrix: 4 sizes x 2 themes x 2 font scales. */
        val all: List<GalleryConfig> = GallerySize.values().flatMap { s -> listOf(true, false).flatMap { d -> SCALES.map { GalleryConfig(s, d, it) } } }
        /** A quick subset for a first look: every size, both themes, scale 1.0. */
        val quick: List<GalleryConfig> = all.filter { it.fontScale == 1.0f }
        fun parse(id: String): GalleryConfig? = all.firstOrNull { it.id == id }
    }
}

/** Things a script can do to a screen after it has settled (taps that are not reachable by composing alone, e.g. a settings page). */
interface GalleryScript {
    /** Clicks the first node whose text or content description contains [text] (merged tree). Returns false when none matched. */
    fun click(text: String): Boolean
    /** Types [value] into the text field whose label/text contains [label]. */
    fun type(label: String, value: String): Boolean
    /** Waits for the screen to react to the last action (a page opening, a sheet sliding in). */
    suspend fun pause(ms: Long = 350)
}

/** What a screen's content gets: the fake state holder. */
class GalleryScope(val fakes: Fakes)

enum class Capture {
    /** The fixed-size content box is recorded into a graphics layer (every screen that lives in the main window). */
    Layer,
    /** The screen opens its own window (a dialog): the dialog's decor view is drawn, at the window size Android gives it. */
    Dialog,
}

/**
 * One thing to look at. [id] is stable (it names the PNG and the inventory line), [board] names the design board it comes from
 * (design/canvas/<board>.dc.html) or "-" when it has none, [source] the main source file. [fake] describes in words what state
 * is faked, so the registry doubles as the inventory's definition of each state.
 */
class GalleryScreen(
    val id: String,
    val group: String,
    val title: String,
    val board: String,
    val source: String,
    val fake: String,
    val capture: Capture = Capture.Layer,
    /** Only meaningful in some sizes (e.g. a tablet-only note); null = all. */
    val sizes: Set<GallerySize>? = null,
    /** Adjusts the faked Configuration (hardware keyboard attached, ...). */
    val configure: (Configuration) -> Unit = {},
    /** Runs after the first settle; the frame is captured after a second, shorter settle. */
    val script: (suspend GalleryScript.() -> Unit)? = null,
    val content: @Composable GalleryScope.() -> Unit,
)

object GalleryRegistry {
    /** Built lazily: the lists are in the Screens*.kt files. */
    val screens: List<GalleryScreen> by lazy { baseScreens() + extraScreens() }

    fun find(id: String): GalleryScreen? = screens.firstOrNull { it.id == id }

    /** Screens that exist only in the github flavor are contributed by a class that only the githubDebug source set has. */
    private fun extraScreens(): List<GalleryScreen> = try {
        @Suppress("UNCHECKED_CAST")
        Class.forName("dev.androkern.app.gallery.FlavorScreens").getMethod("screens").invoke(null) as List<GalleryScreen>
    } catch (_: ClassNotFoundException) { emptyList() }
}
