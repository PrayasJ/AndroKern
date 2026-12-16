package dev.androkern.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp

/** The four loader states of the design board (Loader, "STATES"): determinate progress, done, failed and paused. */
enum class HexState { Progress, Done, Failed, Paused }

/** True when the user turned animations off in Android's developer or accessibility settings (animator scale 0). */
@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember { reducedMotion(android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)) }
}

/** Animator scale 0 means "no motion". */
fun reducedMotion(animatorScale: Float): Boolean = animatorScale == 0f

/**
 * The logo in one of the design's states (Loader board, "STATES"). [HexState.Progress] fills the outline to [fraction] (0..1)
 * and prints the percent in the middle; [HexState.Done] turns the core green with a check; [HexState.Failed] draws a dashed red
 * outline and an alert core; [HexState.Paused] greys the outline and shows two amber pause bars (waiting for network or a resume).
 * Geometry and colours are the board's, unit for unit (96 x 96 view box).
 */
@Composable
fun HexStateMark(state: HexState, size: Dp, modifier: Modifier = Modifier, fraction: Float = 0f) {
    val c = Ak.colors
    val reduced = rememberReducedMotion()
    val label = when (state) { HexState.Progress -> "Working, ${(fraction * 100).toInt()} percent"; HexState.Done -> "Done"; HexState.Failed -> "Failed"; HexState.Paused -> "Paused" }
    val shown = animateFloatAsState(fraction.coerceIn(0f, 1f), if (reduced || state != HexState.Progress) snap() else tween(300), label = "hexprogress")
    val measurer = rememberTextMeasurer()
    val path = remember { HexGeometry.path() }
    Canvas(modifier.size(size).semantics { contentDescription = label }) {
        val px = this.size.width / HexGeometry.VIEW
        scale(px, Offset.Zero) {
            val w = HexGeometry.STROKE
            val core = Offset(HexGeometry.CORE_X, HexGeometry.CORE_Y)
            val len = HexGeometry.perimeter
            when (state) {
                HexState.Progress -> {
                    drawPath(path, c.line, style = Stroke(w, join = StrokeJoin.Round))
                    val f = shown.value
                    if (f > 0f) drawPath(path, c.acc, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(len * f, len + 1f), 0f)))
                }
                HexState.Done -> {
                    drawPath(path, c.acc, style = Stroke(w, join = StrokeJoin.Round))
                    drawCircle(c.acc, 16f, core)
                    val tick = Path().apply { moveTo(40f, 46f); lineTo(46f, 52f); lineTo(57f, 39f) }
                    drawPath(tick, c.accInk, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                HexState.Failed -> {
                    drawPath(path, c.red, style = Stroke(w, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 9f))))
                    drawCircle(c.red, 16f, core)
                    drawLine(c.bg, Offset(48f, 38f), Offset(48f, 47f), 5f, StrokeCap.Round)
                    drawLine(c.bg, Offset(48f, 54f), Offset(48f, 54.5f), 5f, StrokeCap.Round)
                }
                HexState.Paused -> {
                    drawPath(path, c.line, style = Stroke(w, join = StrokeJoin.Round))
                    drawRoundRect(c.amber, Offset(38f, 35f), Size(6f, 22f), CornerRadius(2f))
                    drawRoundRect(c.amber, Offset(52f, 35f), Size(6f, 22f), CornerRadius(2f))
                }
            }
        }
        if (state == HexState.Progress) {
            // The board prints the percent (mono, bold, 17 units, baseline at y = 53) where the other states have their core.
            val txt = measurer.measure("${(shown.value * 100).toInt()}%", TextStyle(color = c.text, fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = (17f * px).toSp()))
            drawText(txt, topLeft = Offset(48f * px - txt.size.width / 2f, 53f * px - txt.firstBaseline))
        }
    }
}
