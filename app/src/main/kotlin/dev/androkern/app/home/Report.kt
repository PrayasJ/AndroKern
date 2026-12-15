package dev.androkern.app.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.MonoFamily
import dev.androkern.installer.Report
import dev.androkern.installer.Status

/** The doctor's results in the design's mono style: status tag coloured, one line per check. */
@Composable
fun ReportView(title: String, report: Report, modifier: Modifier = Modifier) {
    val c = Ak.colors
    AkCard(modifier) {
        Text(title, color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            for (r in report.results) {
                val (tag, col) = when (r.status) { Status.OK -> "OK" to c.acc; Status.WARN -> "WARN" to c.amber; Status.FAIL -> "FAIL" to c.red }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tag, color = col, fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.width(38.dp))
                    Text("${r.name}: ${r.detail}", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        }
    }
}
