package dev.androkern.app.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.AkDark
import dev.androkern.app.ui.AkLight
import dev.androkern.app.ui.LocalThemeController
import dev.androkern.app.ui.ThemeSetting

/** Settings > Appearance: Dark (default), Light or Follow system. Applies at once and only to the app. */
@Composable
fun AppearanceCard() {
    val c = Ak.colors
    val ctl = LocalThemeController.current
    val systemDark = (androidx.compose.ui.platform.LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    AkCard {
        Text("Appearance", color = c.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (opt in ThemeSetting.values()) {
                val on = opt == ctl.setting
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.weight(1f).clip(shape).background(if (on) c.accTint else c.surf2)
                        .border(if (on) 2.dp else 1.dp, if (on) c.acc else c.line, shape)
                        .semantics { role = Role.RadioButton; selected = on; contentDescription = "Theme ${opt.label}" }
                        .clickable { ctl.set(opt) }.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Swatch(opt)
                    Text(opt.label, color = if (on) c.acc else c.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
        Text("Dark is the default. Follow system switches with Android\u2019s setting.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
        Text(appearanceBlurb(ctl.setting), color = c.text, fontSize = 14.sp, lineHeight = 20.sp)
        if (ctl.setting == ThemeSetting.SYSTEM) Text(appearanceNote(ctl.setting, systemDark), color = c.acc, fontSize = 14.sp, lineHeight = 20.sp)
        Text(APPEARANCE_SCOPE, color = c.muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** A tiny preview of the palette: dark, light, or split along the diagonal. */
@Composable
private fun Swatch(opt: ThemeSetting) {
    val line = Ak.colors.line
    Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, line, RoundedCornerShape(10.dp))) {
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            fun panel(p: dev.androkern.app.ui.AkColors, clip: Path?) {
                val draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
                    drawRect(p.bg)
                    drawRoundRect(p.surf, Offset(8.dp.toPx(), 8.dp.toPx()), androidx.compose.ui.geometry.Size(size.width * .5f, 14.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                    drawRoundRect(p.acc, Offset(8.dp.toPx(), size.height - 20.dp.toPx()), androidx.compose.ui.geometry.Size(size.width * .3f, 12.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                }
                if (clip == null) draw() else clipPath(clip) { draw() }
            }
            when (opt) {
                ThemeSetting.DARK -> panel(AkDark, null)
                ThemeSetting.LIGHT -> panel(AkLight, null)
                ThemeSetting.SYSTEM -> {
                    panel(AkLight, null)
                    panel(AkDark, Path().apply { moveTo(size.width, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() })
                }
            }
        }
    }
}
