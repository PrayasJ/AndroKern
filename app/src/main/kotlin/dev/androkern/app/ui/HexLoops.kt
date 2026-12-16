package dev.androkern.app.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/**
 * The four loader loops of the design board (Loader.dc.html), all built from the logo hexagon:
 * DRAW (2.6 s), PULSE (1.8 s), FILL (3.2 s) and CHASE (1.6 s). Which one goes where is decided in [LoaderPolicy].
 */
enum class HexLoopVariant(val periodMs: Int, val description: String) {
    /** The outline draws itself, then the core pops in. First launch and short waits. */
    Draw(2600, "Starting"),
    /** The core breathes and sends a ring outward. Calm idle waiting such as connecting. */
    Pulse(1800, "Connecting"),
    /** The shell fills from the bottom like layers being laid down. Installs and unpacking. */
    Fill(3200, "Installing"),
    /** A bright segment circles the hexagon. A neutral busy indicator. */
    Chase(1600, "Loading"),
}

/** The logo hexagon in the board's 96 x 96 view box: `M48 8 82 27V65L48 84 14 65V27Z`. */
object HexGeometry {
    const val VIEW = 96f
    const val STROKE = 7f
    const val CORE_R = 13f
    const val CORE_X = 48f
    const val CORE_Y = 46f
    val xs = floatArrayOf(48f, 82f, 82f, 48f, 14f, 14f)
    val ys = floatArrayOf(8f, 27f, 65f, 84f, 65f, 27f)

    /** Closed outline length in view-box units (what the board calls pathLength 100). */
    val perimeter: Float = run {
        var sum = 0f
        for (i in xs.indices) { val j = (i + 1) % xs.size; sum += hypot(xs[j] - xs[i], ys[j] - ys[i]) }
        sum
    }

    /** Point at [fraction] (0..1, wrapping) of the way round the outline, starting at the top vertex. */
    fun pointAt(fraction: Float): Pair<Float, Float> {
        var left = (((fraction % 1f) + 1f) % 1f) * perimeter
        for (i in xs.indices) {
            val j = (i + 1) % xs.size
            val l = hypot(xs[j] - xs[i], ys[j] - ys[i])
            if (left <= l) { val k = if (l == 0f) 0f else left / l; return (xs[i] + (xs[j] - xs[i]) * k) to (ys[i] + (ys[j] - ys[i]) * k) }
            left -= l
        }
        return xs[0] to ys[0]
    }

    fun path(): Path = Path().apply { moveTo(xs[0], ys[0]); for (i in 1 until xs.size) lineTo(xs[i], ys[i]); close() }
}

/** Everything one frame of a loop needs. Pure data, so it can be unit-tested without Compose. */
data class LoopFrame(
    /** Fraction of the outline that is drawn (DRAW); 1 = whole outline. */
    val outlineTrim: Float = 1f,
    val outlineAlpha: Float = 1f,
    val coreScale: Float = 1f,
    val coreAlpha: Float = 1f,
    /** PULSE ring: scale of the 13-unit circle and its alpha (0 = not drawn). */
    val ringScale: Float = 1f,
    val ringAlpha: Float = 0f,
    /** FILL: how much of the shell is filled from the bottom (0..1) and its alpha. */
    val fillScale: Float = 0f,
    val fillAlpha: Float = 0f,
    /** CHASE: how far the bright segment has travelled, as a fraction of the outline. */
    val chaseShift: Float = 0f,
)

/** The board's keyframes as functions of the loop position `t` in 0..1. CSS applies the timing function between each pair of keyframes. */
object HexLoopMath {
    /** CSS `ease-in-out`. */
    val easeInOut: Easing = CubicBezierEasing(.42f, 0f, .58f, 1f)
    /** CSS `ease-out`. */
    val easeOut: Easing = CubicBezierEasing(0f, 0f, .58f, 1f)

    /** FILL shell opacity of the board's static (no animation) markup, `opacity=".35"`; the animation itself runs 1 -> 0. */
    const val FILL_STATIC_ALPHA = .35f
    /** Size of the bright CHASE segment, 22 of 100. */
    const val CHASE_SEGMENT = .22f
    const val BREATHE = 1.15f

    private fun seg(t: Float, t0: Float, t1: Float, a: Float, b: Float, ease: Easing): Float = when {
        t <= t0 -> a
        t >= t1 -> b
        else -> a + (b - a) * ease.transform((t - t0) / (t1 - t0))
    }

    /** `hxb`: the core scales to 1.15 at 50 % and back, ease-in-out on each half. */
    fun breathe(t: Float): Float = if (t < .5f) 1f + (BREATHE - 1f) * easeInOut.transform(t / .5f) else BREATHE - (BREATHE - 1f) * easeInOut.transform((t - .5f) / .5f)

    fun frame(variant: HexLoopVariant, t0: Float): LoopFrame {
        val t = t0.coerceIn(0f, 1f)
        return when (variant) {
            // hxd: offset 100 -> 0 over 0..50 %, hold to 88 %, fade out to 100 %. hxc: scale 0 until 30 %, 1.18 at 48 %, 1 at 58 %.
            HexLoopVariant.Draw -> LoopFrame(
                outlineTrim = seg(t, 0f, .5f, 0f, 1f, easeInOut),
                outlineAlpha = seg(t, .88f, 1f, 1f, 0f, easeInOut),
                coreScale = when {
                    t < .48f -> seg(t, .3f, .48f, 0f, 1.18f, easeInOut)
                    else -> seg(t, .48f, .58f, 1.18f, 1f, easeInOut)
                },
                coreAlpha = seg(t, .88f, 1f, 1f, 0f, easeInOut),
            )
            // hxp: ring scale .8 -> 2.6 and alpha .7 -> 0, ease-out; hxb: the core breathes.
            HexLoopVariant.Pulse -> LoopFrame(
                ringScale = .8f + 1.8f * easeOut.transform(t),
                ringAlpha = .7f * (1f - easeOut.transform(t)),
                coreScale = breathe(t),
            )
            // hxf: scaleY 0 -> 1 over 0..70 %, hold to 92 %, fade out to 100 %.
            HexLoopVariant.Fill -> LoopFrame(
                fillScale = seg(t, 0f, .7f, 0f, 1f, easeInOut),
                fillAlpha = seg(t, .92f, 1f, 1f, 0f, easeInOut),
            )
            // hxs: dash offset 0 -> -100, linear; the core breathes (hxb).
            HexLoopVariant.Chase -> LoopFrame(chaseShift = t, coreScale = breathe(t))
        }
    }

    /** What the board shows with `animation:none` (reduced motion): the finished drawing, no ring, the shell filled at its static opacity. */
    fun staticFrame(variant: HexLoopVariant): LoopFrame = when (variant) {
        HexLoopVariant.Draw, HexLoopVariant.Pulse, HexLoopVariant.Chase -> LoopFrame()
        HexLoopVariant.Fill -> LoopFrame(fillScale = 1f, fillAlpha = FILL_STATIC_ALPHA)
    }
}

/**
 * The logo as a loader, one of four loops ([HexLoopVariant]). Motion stops under reduced motion and a static frame is shown.
 * Only the draw phase reads the animation, so a running loader never recomposes.
 */
@Composable
fun HexLoader(size: Dp, variant: HexLoopVariant = HexLoopVariant.Chase, modifier: Modifier = Modifier, description: String = variant.description) {
    val c = Ak.colors
    val still = rememberReducedMotion()
    val t: State<Float>? = if (still) null else rememberInfiniteTransition(label = "hexloop").animateFloat(0f, 1f, infiniteRepeatable(tween(variant.periodMs, easing = LinearEasing)), label = variant.name)
    val path = remember { HexGeometry.path() }
    val staticFrame = remember(variant) { HexLoopMath.staticFrame(variant) }
    Canvas(modifier.size(size).semantics { contentDescription = description }) {
        val f = if (t == null) staticFrame else HexLoopMath.frame(variant, t.value)
        scale(this.size.width / HexGeometry.VIEW, Offset.Zero) { drawLoop(variant, f, path, c) }
    }
}

/** A mark for work in progress: the determinate [HexState.Progress] when [fraction] is known, otherwise the FILL loop. */
@Composable
fun HexWorking(fraction: Float?, size: Dp, modifier: Modifier = Modifier) {
    if (fraction != null) HexStateMark(HexState.Progress, size, modifier, fraction) else HexLoader(size, HexLoopVariant.Fill, modifier)
}

/** A [HexWorking] mark (or a [variant] loop when the amount is unknown) next to the thin bar: the layout of install, backup and update progress rows. */
@Composable
fun WorkBar(fraction: Float?, modifier: Modifier = Modifier, variant: HexLoopVariant = HexLoopVariant.Fill) {
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
        if (fraction != null) HexStateMark(HexState.Progress, 44.dp, fraction = fraction) else HexLoader(44.dp, variant)
        AkBar(fraction, Modifier.weight(1f))
    }
}

private fun DrawScope.drawLoop(variant: HexLoopVariant, f: LoopFrame, path: Path, c: AkColors) {
    val w = HexGeometry.STROKE
    val per = HexGeometry.perimeter
    val center = Offset(HexGeometry.CORE_X, HexGeometry.CORE_Y)
    fun core() { if (f.coreScale > 0f && f.coreAlpha > 0f) drawCircle(c.amber.copy(alpha = f.coreAlpha), HexGeometry.CORE_R * f.coreScale, center) }
    when (variant) {
        HexLoopVariant.Draw -> {
            if (f.outlineTrim > 0f && f.outlineAlpha > 0f) {
                val fx = if (f.outlineTrim >= 1f) null else PathEffect.dashPathEffect(floatArrayOf(per * f.outlineTrim, per), 0f)
                drawPath(path, c.acc.copy(alpha = f.outlineAlpha), style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = fx))
            }
            core()
        }
        HexLoopVariant.Pulse -> {
            drawPath(path, c.acc, style = Stroke(w, join = StrokeJoin.Round))
            if (f.ringAlpha > 0f) drawCircle(c.amber.copy(alpha = f.ringAlpha), HexGeometry.CORE_R * f.ringScale, center, style = Stroke(3f * f.ringScale))
            core()
        }
        HexLoopVariant.Fill -> {
            if (f.fillScale > 0f && f.fillAlpha > 0f) clipPath(path) {
                val h = 76f * f.fillScale
                drawRect(c.acc.copy(alpha = f.fillAlpha), Offset(14f, 8f + 76f - h), Size(68f, h))
            }
            drawPath(path, c.acc, style = Stroke(w, join = StrokeJoin.Round))
            core()
        }
        HexLoopVariant.Chase -> {
            drawPath(path, c.line, style = Stroke(w, join = StrokeJoin.Round))
            val seg = per * HexLoopMath.CHASE_SEGMENT
            drawPath(path, c.acc, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(seg, per - seg), -f.chaseShift * per)))
            core()
        }
    }
}

