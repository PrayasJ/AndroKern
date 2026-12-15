package dev.androkern.app.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Tab strip above the terminal: one chip per session (tap to switch, x to close) and a + to open another. */
@Composable
fun TabBar(tabs: List<Tab>, selectedId: Int, onSelect: (Tab) -> Unit, onClose: (Tab) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color(0xFF14171C)).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        for (t in tabs) {
            val sel = t.id == selectedId
            Row(
                Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (sel) Color(0xFF2A3140) else Color(0xFF1B2028))
                    .semantics { role = Role.Tab; selected = sel; contentDescription = "Terminal ${t.title}" }
                    .clickable { onSelect(t) }.padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t.title, color = if (sel) Color.White else Color(0xFFAAB2C0))
                Text("✕", color = Color(0xFFAAB2C0),
                    modifier = Modifier.heightIn(min = 40.dp).semantics { role = Role.Button; contentDescription = "Close ${t.title}" }
                        .clickable { onClose(t) }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
        Text("＋", color = Color.White,
            modifier = Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1B2028))
                .semantics { role = Role.Button; contentDescription = "New terminal" }
                .clickable { onNew() }.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}
