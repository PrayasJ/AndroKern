package dev.androkern.app.setup.look

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import dev.androkern.app.desktop.Desktop
import dev.androkern.app.desktop.DesktopPreviewSurface
import dev.androkern.app.desktop.DesktopState
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexLoopVariant
import dev.androkern.app.ui.HexLoader
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How long the preview must be held before it shows the previous state. */
const val PEEK_DELAY_MS = 350L

/** What the chrome scene cannot show yet (docs/PHASE9-CHROME.md): said under the preview whenever the scene is on. */
const val CHROME_LIMITS = "Window frames only: titles are not drawn yet (a placeholder bar), corners round only the top of the bar, shadows are stepped boxes and the snap area is colour only."

/** The drawable of the real render for a look slug (`classic`, `high-contrast`, ...), 0 when the build has none. */
private fun stillRes(context: android.content.Context, slug: String): Int =
    context.resources.getIdentifier("look_still_" + slug.replace('-', '_'), "drawable", context.packageName)

/**
 * The preview: the real desktop (compositor surface) in a thin device frame, 16:10. Without a running guest session it shows the compositor's own
 * chrome scene (on the Windows tab, and when the session failed) or the still of the nearest real render, with the matching state on top.
 * Hold it to compare with the state before the last change. A header above shows the fetch that runs now (stage, MB, speed).
 *
 * The chrome theme of the choices is sent to the compositor whenever it changes (`DesktopHost.setChromeTheme`), so Windows options update at
 * once without the engine. [compositorAvailable] false (a build without the library) leaves only the still.
 */
@Composable
fun LookPreview(
    model: LookStudioModel, state: PreviewState, windowsTab: Boolean, onStart: () -> Unit, modifier: Modifier = Modifier,
    compositorAvailable: Boolean = Desktop.available,
) {
    val c = Ak.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val frame = RoundedCornerShape(18.dp)
    val surface = surfaceFor(state, windowsTab, compositorAvailable)
    val kv = model.chromeText()
    val canCompare = model.previous != null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PreviewHeader(model)
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(frame).background(c.deep).border(3.dp, c.line, frame).padding(3.dp).clip(RoundedCornerShape(15.dp))) {
            when (surface) {
                PreviewSurface.Live -> { ChromeOverSession(kv, windowsTab); DesktopPreviewSurface(Modifier.fillMaxSize()) }
                PreviewSurface.ChromeScene -> ChromeScene(kv)
                PreviewSurface.Still -> Still(context, model.stillSlug())
            }
            // Hold to compare: below the state overlays so their buttons stay reachable.
            if (surface != PreviewSurface.Still && (state == PreviewState.Live || canCompare)) {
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
            when (state) {
                PreviewState.NotStarted -> if (surface == PreviewSurface.Still) Centered(dim = true) {
                    Text("Live preview", style = MaterialTheme.typography.titleSmall, color = Color.White)
                    Text("Start the desktop to see every change on it.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .85f), textAlign = TextAlign.Center)
                    AkButton("Start preview", onStart)
                } else StartStrip(onStart)
                PreviewState.Starting -> Centered(dim = true) {
                    HexLoader(56.dp, HexLoopVariant.Pulse)
                    Text("Starting the desktop\u2026", style = MaterialTheme.typography.titleSmall, color = Color.White)
                    Text("A few seconds the first time.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .85f))
                }
                is PreviewState.Unavailable -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    Column(
                        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .72f)).padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            HexStateMark(HexState.Failed, 24.dp)
                            Text("Not the live desktop. ${state.message}", style = MaterialTheme.typography.bodySmall, color = Color.White, maxLines = 3)
                        }
                        AkButton("Try again", onStart, kind = BtnKind.Tonal)
                    }
                }
                PreviewState.Live -> {}
            }
            if (state == PreviewState.Live || surface == PreviewSurface.ChromeScene) Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopStart) {
                when {
                    model.peeking -> Pill("Before", PillKind.Warn)
                    canCompare -> Pill("Hold to compare", PillKind.Neutral)
                }
            }
        }
        if (surface == PreviewSurface.ChromeScene || (surface == PreviewSurface.Live && windowsTab)) {
            Text(CHROME_LIMITS, style = MaterialTheme.typography.bodySmall, color = Ak.colors.muted)
        }
    }
}

/** The line above the preview: the fetch that runs now, or the cleanup result. Empty (zero height) otherwise. */
@Composable
fun PreviewHeader(model: LookStudioModel, modifier: Modifier = Modifier) {
    val c = Ak.colors
    val active = model.activeFetch()
    if (active != null) {
        val (o, p) = active
        Column(
            modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surf2).padding(horizontal = 12.dp, vertical = 8.dp)
                .semantics { contentDescription = "Installing ${o.name}. ${p.stageLine}" + (p.percent?.let { ", $it percent" } ?: "") },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Installing ${o.name} \u00b7 ${p.stageLine}", style = MaterialTheme.typography.labelMedium, color = c.text, maxLines = 2)
            AkBar(p.fraction, Modifier.fillMaxWidth())
            p.transferLine?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.muted) }
        }
    } else if (model.cleanedTotalMb > 0) {
        Row(
            modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.accTint).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HexStateMark(HexState.Done, 22.dp)
            Text("Cleaned up ${model.cleanedTotalMb} MB of downloads", style = MaterialTheme.typography.labelMedium, color = c.acc)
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
private fun StartStrip(onStart: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.BottomEnd) { AkButton("Start preview", onStart, kind = BtnKind.Tonal) }
}

@Composable
private fun Centered(dim: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(if (dim) Color.Black.copy(alpha = .55f) else Color.Transparent), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), content = { content() })
    }
}

/**
 * The compositor alone, no guest session: start it (inner window manager), attach the surface, send the chrome theme, turn the demo scene on
 * (docs/PHASE9-CHROME.md). Leaving turns the scene off and stops the compositor again unless a real session has taken it over meanwhile.
 */
@Composable
private fun ChromeScene(kv: String) {
    val host = Desktop.host
    DisposableEffect(Unit) {
        var started = false
        var wasInner = host.innerWm
        val layout = Desktop.layout
        val starter = Thread({
            if (!host.running && layout != null) { host.innerWm = true; started = host.start(File(layout.rootfs, "tmp/xdg")) }
            host.setChromePreview(true)
        }, "look-chrome-start")
        starter.start()
        onDispose {
            host.setChromePreview(false)
            val idle = Desktop.state.value.let { it is DesktopState.Stopped || it is DesktopState.Failed }
            Thread({ starter.join(); if (started && idle) { host.stop(); host.innerWm = wasInner } }, "look-chrome-stop").start()
        }
    }
    LaunchedEffect(kv) { withContext(Dispatchers.IO) { host.setChromeTheme(kv) } }
    DesktopPreviewSurface(Modifier.fillMaxSize())
}

/** With the guest session on the surface: the theme follows every choice; the demo scene is on only while the Windows tab is open. */
@Composable
private fun ChromeOverSession(kv: String, scene: Boolean) {
    val host = Desktop.host
    LaunchedEffect(kv) { withContext(Dispatchers.IO) { host.setChromeTheme(kv) } }
    DisposableEffect(scene) {
        host.setChromePreview(scene)
        onDispose { host.setChromePreview(false) }
    }
}
