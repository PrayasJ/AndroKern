@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package dev.androkern.app.gallery

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.AndroKernTheme
import dev.androkern.app.ui.ThemeController
import dev.androkern.app.ui.ThemeSetting
import dev.androkern.installer.StateStore

/** Pixels per dp the stage is drawn at: phones at 1.5, tablets at 1.0 (keeps the PNGs small and still readable). */
fun renderDensity(size: GallerySize) = if (size == GallerySize.Phone || size == GallerySize.PhoneLand) 1.5f else 1.0f

/** What the host needs from a drawn stage: where it is, how to record it, and the semantics tree for checks and scripts. */
class StageHandle {
    var layer: GraphicsLayer? = null
    var bounds: Rect = Rect.Zero
    var view: View? = null
    val owner get() = (view as? RootForTest)?.semanticsOwner
}

/**
 * Draws [screen] in the fixed-size window of [cfg]: the Configuration the app reads for its responsive logic (screenWidthDp/HeightDp,
 * orientation, uiMode, fontScale), the matching Density, the app theme, and no window insets (the real device's bars would move
 * the layout around depending on which tablet runs the gallery).
 */
@Composable
fun GalleryStage(screen: GalleryScreen, cfg: GalleryConfig, fakes: Fakes, handle: StageHandle, modifier: Modifier = Modifier) {
    val base = LocalConfiguration.current
    val conf = remember(cfg, screen) {
        Configuration(base).apply {
            screenWidthDp = cfg.size.wDp; screenHeightDp = cfg.size.hDp
            smallestScreenWidthDp = minOf(cfg.size.wDp, cfg.size.hDp)
            orientation = if (cfg.portrait) Configuration.ORIENTATION_PORTRAIT else Configuration.ORIENTATION_LANDSCAPE
            fontScale = cfg.fontScale
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (cfg.dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            keyboard = Configuration.KEYBOARD_NOKEYS; hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_YES
            screen.configure(this)
        }
    }
    val density = remember(cfg) { Density(renderDensity(cfg.size), cfg.fontScale) }
    val theme = remember(cfg) { ThemeController(null as StateStore?).also { it.poke("setting", if (cfg.dark) ThemeSetting.DARK else ThemeSetting.LIGHT) } }
    val layer = rememberGraphicsLayer()
    handle.layer = layer
    handle.view = LocalView.current
    CompositionLocalProvider(LocalConfiguration provides conf, LocalDensity provides density) {
        AndroKernTheme(dark = cfg.dark, controller = theme) {
            Surface(
                modifier.requiredSize(cfg.size.wDp.dp, cfg.size.hDp.dp)
                    .testTag("gallery-stage")
                    .onGloballyPositioned { handle.bounds = it.boundsInRoot() }
                    .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }
                    .consumeWindowInsets(WindowInsets.safeDrawing),
                color = MaterialTheme.colorScheme.background,
            ) { GalleryScope(fakes).run { screen.content(this) } }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------- checks

data class Issue(val kind: String, val severity: String, val text: String, val detail: String = "")

object Analysis {
    private const val MIN_TARGET_DP = 44f

    /** Text that is cut or runs out of its box, controls without a name, tiny touch targets, content that sits outside the window. */
    fun check(handle: StageHandle, density: Float): List<Issue> {
        val owner = handle.owner ?: return listOf(Issue("analysis", "info", "no semantics owner"))
        val out = ArrayList<Issue>()
        val b = handle.bounds

        fun walkUnmerged(n: SemanticsNode, inV: Boolean, inH: Boolean) {
            val cfg = n.config
            val v = inV || cfg.contains(SemanticsProperties.VerticalScrollAxisRange)
            val h = inH || cfg.contains(SemanticsProperties.HorizontalScrollAxisRange)
            val text = cfg.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
            val r = n.boundsInRoot
            if (text != null && text.isNotBlank() && r.width > 0 && r.height > 0) {
                val layouts = ArrayList<TextLayoutResult>()
                cfg.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.firstOrNull()?.let { t ->
                    val ellipsized = (0 until t.lineCount).any { t.isLineEllipsized(it) }
                    val sample = text.take(70)
                    // Width: judged from the real line extents (didOverflowWidth is also true for text that merely fills a wrap-content Row).
                    val widthOver = (0 until t.lineCount).any { t.getLineRight(it) - t.getLineLeft(it) > t.size.width + 1.5f }
                    when {
                        widthOver || t.didOverflowHeight ->
                            out += Issue("text-clipped", "error", sample, "width=$widthOver height=${t.didOverflowHeight} box=${r.width.toInt()}x${r.height.toInt()}px")
                        ellipsized || t.multiParagraph.didExceedMaxLines ->
                            out += Issue("text-truncated", "warn", sample, "lines=${t.lineCount} ellipsized=$ellipsized maxLines=${t.layoutInput.maxLines}")
                    }
                }
                if (!h && (r.right > b.right + 2 || r.left < b.left - 2)) out += Issue("offscreen-x", "error", text.take(70), "x=${(r.left - b.left).toInt()}..${(r.right - b.left).toInt()} of ${b.width.toInt()}px")
                if (!v && r.bottom > b.bottom + 2) out += Issue("offscreen-y", "error", text.take(70), "bottom=${(r.bottom - b.top).toInt()} of ${b.height.toInt()}px, not in a scrollable")
            }
            for (c in n.children) walkUnmerged(c, v, h)
        }
        fun stageOf(root: SemanticsNode): SemanticsNode? {
            if (root.config.getOrNull(SemanticsProperties.TestTag) == "gallery-stage") return root
            for (c in root.children) stageOf(c)?.let { return it }
            return null
        }
        val uStage = stageOf(owner.unmergedRootSemanticsNode) ?: return listOf(Issue("analysis", "info", "stage node not found"))
        walkUnmerged(uStage, false, false)

        fun walkMerged(n: SemanticsNode) {
            val cfg = n.config
            if (cfg.contains(SemanticsActions.OnClick)) {
                val label = (cfg.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: "") + (cfg.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "")
                val r = n.boundsInRoot
                if (label.isBlank() && r.width > 0 && r.height > 0) out += Issue("no-label", "error", "clickable at ${(r.left - b.left).toInt()},${(r.top - b.top).toInt()} ${r.width.toInt()}x${r.height.toInt()}px", "no text and no content description")
                val minDp = minOf(r.width, r.height) / density
                if (r.width > 0 && minDp < MIN_TARGET_DP) out += Issue("small-target", "info", label.take(50).ifBlank { "(unnamed)" }, "%.0f dp".format(minDp))
            }
            for (c in n.children) walkMerged(c)
        }
        stageOf(owner.rootSemanticsNode)?.let { walkMerged(it) }
        return out.distinctBy { it.kind + it.text + it.detail }
    }

    /** A [GalleryScript] over the live semantics tree: actions are invoked exactly as a screen reader's tap would. */
    fun script(handle: StageHandle): GalleryScript = object : GalleryScript {
        private fun all(): List<SemanticsNode> {
            val owner = handle.owner ?: return emptyList()
            val acc = ArrayList<SemanticsNode>()
            fun rec(n: SemanticsNode) { acc += n; n.children.forEach(::rec) }
            rec(owner.rootSemanticsNode); return acc
        }
        private fun labelOf(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: "") + " " + (n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "")
        override fun click(text: String): Boolean {
            val clickable = all().filter { it.config.contains(SemanticsActions.OnClick) }
            val n = clickable.firstOrNull { labelOf(it).trim().startsWith(text, ignoreCase = true) } ?: clickable.firstOrNull { labelOf(it).contains(text, ignoreCase = true) } ?: return false
            return n.config[SemanticsActions.OnClick].action?.invoke() ?: false
        }
        override suspend fun pause(ms: Long) { kotlinx.coroutines.delay(ms) }
        override fun type(label: String, value: String): Boolean {
            val fields = all().filter { it.config.contains(SemanticsActions.SetText) }
            val n = label.removePrefix("#").toIntOrNull()?.let { fields.getOrNull(it) } ?: fields.firstOrNull { labelOf(it).contains(label, ignoreCase = true) } ?: return false
            return n.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) ?: false
        }
    }
}
