package dev.androkern.app.home

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.setup.DesktopScale
import dev.androkern.app.setup.DesktopSettings
import dev.androkern.app.setup.ScaleSetting
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.MonoFamily
import dev.androkern.installer.Layout

/** Settings > Desktop: the scale (Auto, 1x, 2x, 3x). It takes effect the next time the desktop starts. */
@Composable
fun DesktopSettingsCard(layout: Layout) {
    val c = Ak.colors
    val settings = remember(layout) { DesktopSettings(layout) }
    var current by remember { mutableStateOf(settings.scale) }
    val metrics = LocalContext.current.resources.displayMetrics
    val bounds = LocalContext.current.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
    val scale = DesktopScale.resolve(current, metrics.densityDpi)
    AkCard {
        Text("Desktop", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Scale", color = c.text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surf2).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (opt in ScaleSetting.values()) {
                val on = opt == current
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) c.acc else c.surf2)
                        .semantics { role = Role.RadioButton; selected = on; contentDescription = "Scale ${opt.label}" }
                        .clickable { current = opt; settings.scale = opt }.padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(opt.label, color = if (on) c.accInk else c.text, fontWeight = FontWeight.Medium, fontSize = 14.sp) }
            }
        }
        Row {
            Text("Apps see", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(DesktopScale.logicalLabel(bounds.width(), bounds.height(), scale) + if (current == ScaleSetting.AUTO) "  (${DesktopScale.env(scale)}x)" else "", color = c.text, fontFamily = MonoFamily, fontSize = 13.sp)
        }
        Text("Larger scale makes everything bigger and sharper; whole numbers are fastest for desktop apps. Applies the next time the desktop starts.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}
