package dev.androkern.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared pieces of the backup, update, migrate and keep-running flows (design boards: the info strip, the status head, the mono box). */

/** The rounded info strip under a flow's text. [error] is the red variant, [warn] the amber one. */
@Composable
fun FlowNotice(text: String, modifier: Modifier = Modifier, error: Boolean = false, warn: Boolean = false) {
    val c = Ak.colors
    Text(text, color = if (error) c.red else if (warn) c.amber else c.muted, style = MaterialTheme.typography.bodySmall,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (error) c.redTint else c.surf2).padding(14.dp))
}

/** A status line: [pill] and a bold [title], used for "Backup saved", "Limit lifted", "That did not work". */
@Composable
fun StatusHead(title: String, pill: String? = null, kind: PillKind = PillKind.Good) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        // The outcome is shown as the logo in its state (Loader board), not only as text.
        when (kind) { PillKind.Good -> HexStateMark(HexState.Done, 28.dp); PillKind.Bad -> HexStateMark(HexState.Failed, 28.dp); PillKind.Warn -> HexStateMark(HexState.Paused, 28.dp); else -> {} }
        if (pill != null) Pill(pill, kind)
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}

/** Monospace, selectable box for checksums, commands and read-back values. */
@Composable
fun MonoBox(text: String, modifier: Modifier = Modifier) {
    val c = Ak.colors
    SelectionContainer {
        Text(text, fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 17.sp, color = c.text,
            modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.deep).padding(14.dp))
    }
}

/** A label and a value on one line (the restore preview rows: User, Files, Made by). */
@Composable
fun KeyValueRow(label: String, value: String, mono: Boolean = false) {
    val c = Ak.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = c.muted, fontSize = 14.sp)
        Text(value, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = if (mono) MonoFamily else null)
    }
}

/** A small uppercase section label ("WHAT IS NEW", "PREVIOUS BACKUPS"). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), color = Ak.colors.muted, fontFamily = MonoFamily, fontSize = 11.sp, letterSpacing = 1.sp, modifier = modifier)
}

@Composable
fun FlowColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
