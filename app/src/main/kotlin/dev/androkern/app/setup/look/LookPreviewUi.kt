package dev.androkern.app.setup.look

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.androkern.app.desktop.DesktopPreviewSurface
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexLoader
import dev.androkern.app.ui.HexLoopVariant
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the preview must be held before it shows the previous state. */
const val PEEK_DELAY_MS = 350L

/** The drawable of the real render for a look slug (`classic`, `high-contrast`, ...), 0 when the build has none. */
private fun stillRes(context: android.content.Context, slug: String): Int =
    context.resources.getIdentifier("look_still_" + slug.replace('-', '_'), "drawable", context.packageName)

/** True when the user turned animations off in Android's settings (or the developer option sets the scale to 0). */
fun motionReduced(context: android.content.Context): Boolean =
    dev.androkern.app.ui.reducedMotion(android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f))

/**
 * The preview: the real desktop (compositor surface) in a thin device frame, 16:10. While the session is not running it shows the
 * static real render of the nearest look with the matching state on top (Start preview, Starting, Unavailable). Hold it to
 * compare with the state before the last change.
 *
 * [chromePreview] is the slot for the compositor's own chrome preview scene (nativeChromePreview); it replaces the still when
 * the session failed and the host has such a scene.
 */
@Composable
fun LookPreview(
    model: LookStudioModel, state: PreviewState, onStart: () -> Unit, modifier: Modifier = Modifier,
    chromePreview: (@Composable (Modifier) -> Unit)? = null,
) {
    val c = Ak.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val frame = RoundedCornerShape(18.dp)
    val slug = stillFor(model.shown)
    val canCompare = model.previous != null
    Box(
        modifier.aspectRatio(1.6f).clip(frame).background(c.deep).border(3.dp, c.line, frame)
            .padding(3.dp).clip(RoundedCornerShape(15.dp)),
    ) {
        when (state) {
            PreviewState.Live -> DesktopPreviewSurface(Modifier.fillMaxSize())
            is PreviewState.Unavailable -> if (chromePreview != null) chromePreview(Modifier.fillMaxSize()) else Still(context, slug)
            else -> Still(context, slug)
        }
        // Hold to compare: the layer sits over the surface (which gets no touch) and starts the peek after a short hold.
        // It is below the state overlays so their buttons stay reachable.
        if (state == PreviewState.Live || (state is PreviewState.Unavailable && canCompare)) {
            Box(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = if (canCompare) "Preview. Press and hold to compare with before." else "Preview" }
                    .pointerInput(canCompare) {
                        detectTapGestures(onPress = {
                            if (!canCompare) return@detectTapGestures
                            val hold = scope.launch { delay(PEEK_DELAY_MS); model.startPeek() }
                            tryAwaitRelease()
                            hold.cancel(); model.endPeek()
                        })
                    },
            )
        }
        // Overlays for the states without the live desktop.
        when (state) {
            PreviewState.NotStarted -> Centered(dim = true) {
                Text("Live preview", style = MaterialTheme.typography.titleSmall, color = Color.White)
                Text("Start the desktop to see every change on it.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .85f), textAlign = TextAlign.Center)
                AkButton("Start preview", onStart)
            }
            PreviewState.Starting -> Centered(dim = true) {
                if (motionReduced(context)) HexMark(56.dp) else HexLoader(56.dp, HexLoopVariant.Pulse)
                Text("Starting the desktop\u2026", style = MaterialTheme.typography.titleSmall, color = Color.White)
                Text("A few seconds the first time.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .85f))
            }
            is PreviewState.Unavailable -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Column(
                    Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .72f)).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("A picture, not the live desktop. ${state.message}", style = MaterialTheme.typography.bodySmall, color = Color.White, textAlign = TextAlign.Center, maxLines = 3)
                    AkButton("Try again", onStart, kind = BtnKind.Tonal)
                }
            }
            PreviewState.Live -> {}
        }
        if (state == PreviewState.Live || state is PreviewState.Unavailable) Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopStart) {
            when {
                model.peeking -> Pill("Before", PillKind.Warn)
                canCompare -> Pill("Hold to compare", PillKind.Neutral)
            }
        }
    }
}

@Composable
private fun Still(context: android.content.Context, slug: String) {
    val res = remember(slug) { stillRes(context, slug) }
    if (res != 0) Image(painterResource(res), contentDescription = "Picture of the $slug look", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Box(Modifier.fillMaxSize().background(Ak.colors.surf2))
}

@Composable
private fun Centered(dim: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(if (dim) Color.Black.copy(alpha = .55f) else Color.Transparent), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), content = { content() })
    }
}
