package dev.androkern.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shown while the app checks its storage and runs the doctor, right after the launch splash. [lines] are the finished checks. */
@Composable
fun StartingScreen(lines: List<String>, modifier: Modifier = Modifier) {
    val c = Ak.colors
    Box(modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HexLoader(104.dp)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = c.text)) { append("Andro") }
                withStyle(SpanStyle(color = c.acc)) { append("Kern") }
            }, style = MaterialTheme.typography.headlineMedium)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (l in lines) Text(l, color = c.muted, fontFamily = MonoFamily, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
        AkBar(null, Modifier.align(Alignment.BottomCenter).padding(horizontal = 48.dp, vertical = 72.dp).widthIn(max = 420.dp).fillMaxWidth())
    }
}
