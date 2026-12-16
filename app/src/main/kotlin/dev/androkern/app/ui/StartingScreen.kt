package dev.androkern.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shown while the app checks its storage and runs the doctor, right after the launch splash (design: Splash, "Starting the
 * system"). [lines] are the checks so far; a line that is not finished (no check mark) gets a blinking block cursor.
 */
@Composable
fun StartingScreen(lines: List<String>, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val still = rememberReducedMotion()
    val blink = rememberInfiniteTransition(label = "cursor")
    val cursorAlpha by blink.animateFloat(1f, 0f, infiniteRepeatable(tween(530), RepeatMode.Reverse), label = "cursorAlpha")
    Box(modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(30.dp)) {
            val first = rememberSaveable { LoaderPolicy.isFirstLaunchInProcess() }
            HexLoader(104.dp, LoaderPolicy.sessionStart(first), description = "Starting")
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = c.text)) { append("Andro") }
                    withStyle(SpanStyle(color = c.acc)) { append("Kern") }
                }, style = MaterialTheme.typography.headlineMedium)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    for ((i, l) in lines.withIndex()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(l, color = c.muted, fontFamily = MonoFamily, fontSize = 13.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
                            if (i == lines.lastIndex && showsCursor(l)) {
                                Canvas(Modifier.padding(start = 3.dp).size(7.dp, 14.dp)) { drawRoundRect(c.text.copy(alpha = if (still) 1f else cursorAlpha), Offset.Zero, Size(size.width, size.height), CornerRadius(1f)) }
                            }
                        }
                    }
                }
            }
        }
        // Thin bar at the bottom, as in the board: 4 dp, 60 dp in from each side.
        AkThinBar(Modifier.align(Alignment.BottomCenter).padding(horizontal = 60.dp, vertical = 80.dp).widthIn(max = 420.dp).fillMaxWidth())
    }
}

/** A line still in progress (no check mark, not an ellipsis placeholder) gets the cursor. */
fun showsCursor(line: String): Boolean = !line.trimEnd().endsWith("✓")

/** The 4 dp indeterminate bar of the splash board. */
@Composable
private fun AkThinBar(modifier: Modifier) {
    val c = Ak.colors
    val still = rememberReducedMotion()
    val t = rememberInfiniteTransition(label = "thinbar")
    val sweep by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = HexLoopMath.easeInOut)), label = "sweep")
    Canvas(modifier.height(4.dp).clip(CircleShape).background(c.line)) {
        val w = size.width * .4f
        // The board: translateX(-110%) -> translateX(260%) of the bar's own width.
        val x = if (still) 0f else w * (-1.1f + 3.7f * sweep)
        drawRoundRect(c.acc, Offset(x, 0f), Size(w, size.height), CornerRadius(size.height / 2))
    }
}
