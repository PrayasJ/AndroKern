package dev.androkern.app.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.MonoFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

enum class Dest(val label: String) { Home("Home"), Sessions("Sessions"), Backups("Backups"), Settings("Settings") }

/** Icons are drawn here so the app needs no icon library. 24-unit grid scaled to the box. */
@Composable
fun NavIcon(dest: Dest, color: Color, modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier) {
        val u = size.width / 24f
        val st = Stroke(width = 2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        when (dest) {
            Dest.Home -> drawPath(Path().apply {
                moveTo(4 * u, 11 * u); lineTo(12 * u, 4 * u); lineTo(20 * u, 11 * u); lineTo(20 * u, 20 * u)
                lineTo(14.5f * u, 20 * u); lineTo(14.5f * u, 14 * u); lineTo(9.5f * u, 14 * u); lineTo(9.5f * u, 20 * u)
                lineTo(4 * u, 20 * u); close()
            }, color, style = st)
            Dest.Sessions -> {
                drawPath(Path().apply { moveTo(5 * u, 7 * u); lineTo(11 * u, 12 * u); lineTo(5 * u, 17 * u) }, color, style = st)
                drawLine(color, p(13, 18), p(19, 18), st.width, StrokeCap.Round)
            }
            Dest.Backups -> {
                drawLine(color, p(12, 4), p(12, 15), st.width, StrokeCap.Round)
                drawPath(Path().apply { moveTo(7 * u, 10.5f * u); lineTo(12 * u, 15.5f * u); lineTo(17 * u, 10.5f * u) }, color, style = st)
                drawLine(color, p(5, 20), p(19, 20), st.width, StrokeCap.Round)
            }
            Dest.Settings -> {
                drawCircle(color, 3.5f * u, p(12, 12), style = st)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val (c, s) = Math.cos(a).toFloat() to Math.sin(a).toFloat()
                    drawLine(color, p(12 + 6.5f * c, 12 + 6.5f * s), p(12 + 9f * c, 12 + 9f * s), st.width, StrokeCap.Round)
                }
            }
        }
    }
}

private fun DrawScope.p(x: Int, y: Int) = Offset(x * size.width / 24f, y * size.height / 24f)

/** Phone: bottom bar, selected item gets the pill highlight. */
@Composable
fun BottomBar(selected: Dest, badge: Map<Dest, Int>, onSelect: (Dest) -> Unit) {
    val c = Ak.colors
    Column(Modifier.fillMaxWidth().background(c.deep)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceAround) {
            for (d in Dest.values()) {
                val sel = d == selected
                Column(
                    Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (sel) c.surf2 else Color.Transparent)
                        .selectable(sel, role = Role.Tab, onClick = { onSelect(d) })
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    NavIcon(d, if (sel) c.acc else c.muted)
                    Text(label(d, badge), color = if (sel) c.text else c.muted, fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
    }
}

private fun label(d: Dest, badge: Map<Dest, Int>): String = badge[d]?.takeIf { it > 0 }?.let { "${d.label} · $it" } ?: d.label

/** Tablet (width >= 600dp): left rail with the app name, destinations and the version at the foot. */
@Composable
fun NavRail(selected: Dest, badge: Map<Dest, Int>, version: String, onSelect: (Dest) -> Unit) {
    val c = Ak.colors
    Row(Modifier.fillMaxHeight().background(c.deep)) {
        Column(Modifier.width(220.dp).fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HexMark(28.dp)
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = c.text)) { append("Andro") }
                    withStyle(SpanStyle(color = c.acc)) { append("Kern") }
                }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            for (d in Dest.values()) {
                val sel = d == selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (sel) c.surf2 else Color.Transparent)
                        .selectable(sel, role = Role.Tab, onClick = { onSelect(d) })
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    NavIcon(d, if (sel) c.acc else c.muted, Modifier.size(22.dp))
                    Text(label(d, badge), color = if (sel) c.text else c.muted, fontSize = 15.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
            Spacer(Modifier.weight(1f))
            Text(version, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(c.line))
    }
}
