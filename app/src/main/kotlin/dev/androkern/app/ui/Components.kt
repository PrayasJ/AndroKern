package dev.androkern.app.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.getValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class BtnKind { Primary, Outline, Danger, Tonal }

/** The design's button: 56 dp, rounded 20, bold 16. Primary is the green call to action; one per screen. */
@Composable
fun AkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: BtnKind = BtnKind.Primary, enabled: Boolean = true) {
    val c = Ak.colors
    val shape = RoundedCornerShape(20.dp)
    val pad = PaddingValues(horizontal = 20.dp)
    val m = modifier.height(56.dp)
    when (kind) {
        BtnKind.Primary -> Button(onClick, m, enabled, shape, ButtonDefaults.buttonColors(c.acc, c.accInk, c.surf2, c.muted), contentPadding = pad) { Label(text) }
        BtnKind.Tonal -> Button(onClick, m, enabled, shape, ButtonDefaults.buttonColors(c.surf2, c.text, c.surf2, c.muted), contentPadding = pad) { Label(text) }
        BtnKind.Outline -> OutlinedButton(onClick, m, enabled, shape, ButtonDefaults.outlinedButtonColors(Color.Transparent, c.acc, Color.Transparent, c.muted), border = BorderStroke(1.dp, if (enabled) c.acc else c.line), contentPadding = pad) { Label(text) }
        BtnKind.Danger -> OutlinedButton(onClick, m, enabled, shape, ButtonDefaults.outlinedButtonColors(Color.Transparent, c.red, Color.Transparent, c.muted), border = BorderStroke(1.dp, c.red), contentPadding = pad) { Label(text) }
    }
}
@Composable private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A surface card: 18 dp corners, 1 dp line. [dashed] is the "not installed yet" look. */
@Composable
fun AkCard(modifier: Modifier = Modifier, dashed: Boolean = false, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = Ak.colors
    val shape = RoundedCornerShape(18.dp)
    val base = modifier.clip(shape).background(tint ?: c.surf)
    val bordered = if (dashed) base.dashedBorder(c.line, 18.dp) else base.border(1.dp, c.line, shape)
    Column(bordered.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

private fun Modifier.dashedBorder(color: Color, radius: Dp): Modifier = this.drawWithContent {
    drawContent()
    drawRoundRect(color, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))), cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx()))
}

enum class PillKind { Good, Warn, Info, Bad, Neutral }

@Composable
fun Pill(text: String, kind: PillKind = PillKind.Good) {
    val c = Ak.colors
    val (bg, fg) = when (kind) {
        PillKind.Good -> c.accTint to c.acc; PillKind.Warn -> c.amber.copy(alpha = .16f) to c.amber
        PillKind.Info -> c.blue.copy(alpha = .16f) to c.blue; PillKind.Bad -> c.redTint to c.red; PillKind.Neutral -> c.surf2 to c.muted
    }
    Text(text, color = fg, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp))
}

enum class StageState { Done, Active, Error, Pending }

/** One line of an install or add-on checklist: a status badge, the step name and an optional detail. */
@Composable
fun StageRow(title: String, state: StageState, detail: String? = null) {
    val c = Ak.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics { contentDescription = "$title, ${state.name.lowercase()}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(24.dp)) {
                when (state) {
                    StageState.Done -> { drawCircle(c.acc)
                        val p = Path().apply { moveTo(size.width * .29f, size.height * .52f); lineTo(size.width * .44f, size.height * .67f); lineTo(size.width * .72f, size.height * .36f) }
                        drawPath(p, c.accInk, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) }
                    StageState.Active -> { drawCircle(c.line, style = Stroke(3.dp.toPx()))
                        drawArc(c.amber, -90f, 90f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)) }
                    StageState.Error -> { drawCircle(c.red)
                        drawLine(c.bg, Offset(size.width * .34f, size.height * .34f), Offset(size.width * .66f, size.height * .66f), 2.4.dp.toPx(), StrokeCap.Round)
                        drawLine(c.bg, Offset(size.width * .66f, size.height * .34f), Offset(size.width * .34f, size.height * .66f), 2.4.dp.toPx(), StrokeCap.Round) }
                    StageState.Pending -> drawCircle(c.line, style = Stroke(2.dp.toPx()))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = if (state == StageState.Pending) FontWeight.Normal else FontWeight.SemiBold),
                color = if (state == StageState.Pending) c.muted else c.text)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A thin progress bar. [fraction] null means "working, no measure yet". */
@Composable
fun AkBar(fraction: Float?, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "bar")
    val sweep by infinite.animateFloat(initialValue = 0f, targetValue = 1f, animationSpec = androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1400, easing = androidx.compose.animation.core.LinearEasing)), label = "sweep")
    Canvas(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.line)) {
        if (fraction != null) drawRoundRect(c.acc, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        else { val w = size.width * .3f; drawRoundRect(c.acc, Offset((size.width + w) * sweep - w, 0f), Size(w, size.height), androidx.compose.ui.geometry.CornerRadius(size.height / 2)) }
    }
}

/** Monospace box for the last lines of tool output. */
@Composable
fun LogBox(text: String, modifier: Modifier = Modifier) {
    val c = Ak.colors
    Text(text, color = c.muted, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = MonoFamily, maxLines = 3, overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.deep).padding(14.dp))
}

/** The logo: hexagon outline with an amber core (assets/branding/logo.svg). */
@Composable
fun HexMark(size: Dp, modifier: Modifier = Modifier) {
    val c = Ak.colors
    Canvas(modifier.size(size).semantics { contentDescription = "AndroKern" }) {
        val s = this.size.width / 96f
        val p = Path().apply { moveTo(48 * s, 8 * s); lineTo(82 * s, 27 * s); lineTo(82 * s, 65 * s); lineTo(48 * s, 84 * s); lineTo(14 * s, 65 * s); lineTo(14 * s, 27 * s); close() }
        drawPath(p, c.acc, style = Stroke(7 * s, join = StrokeJoin.Round))
        drawCircle(c.amber, 13 * s, Offset(48 * s, 46 * s))
    }
}

/** The logo as a loader: the outline with a green arc chasing around it and the core breathing (design: "starting the system"). */
@Composable
fun HexLoader(size: Dp, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "hexloader")
    val chase by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.LinearEasing)), label = "chase")
    val breathe by t.animateFloat(1f, 1.15f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "breathe")
    Canvas(modifier.size(size).semantics { contentDescription = "Loading" }) {
        val s = this.size.width / 96f
        val p = Path().apply { moveTo(48 * s, 8 * s); lineTo(82 * s, 27 * s); lineTo(82 * s, 65 * s); lineTo(48 * s, 84 * s); lineTo(14 * s, 65 * s); lineTo(14 * s, 27 * s); close() }
        drawPath(p, c.line, style = Stroke(7 * s, join = StrokeJoin.Round))
        val len = android.graphics.PathMeasure(p.asAndroidPath(), true).length
        val dash = len * .22f
        drawPath(p, c.acc, style = Stroke(7 * s, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, len - dash), -chase * len)))
        drawCircle(c.amber, 13 * s * breathe, Offset(48 * s, 46 * s))
    }
}
