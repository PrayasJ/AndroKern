package dev.androkern.app.gallery

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * DEBUG-ONLY screen gallery. Start it with `adb shell am start -n dev.androkern/dev.androkern.app.gallery.GalleryActivity` plus extras:
 *   (none)                              the list of screens
 *   --es screen <id> [--es config <id>] one screen, with prev/next/config buttons (config: phone-dark-1.0, tabland-light-1.3, ...)
 *   --ez runall true                    walk the matrix, write cache/gallery/<screen>__<config>.png and cache/gallery/report.json
 *       [--es screens a,b.,c]           only these ids; a trailing dot or star selects a whole group prefix ("setup.")
 *       [--es configs all|quick|id,id]  default quick (every size, both themes, font scale 1.0); all = 16 per screen
 * It runs in its own process (:gallery) over a sandbox data root in cache/gallery/sandbox; the real app data is never opened.
 * Exported only so `adb shell am start` may launch it; it is in the debug manifest and holds nothing but fake data.
 */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A run takes minutes: the screen must not time out (frames stop when it does), and a locked screen must not hide the gallery.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true); setTurnScreenOn(true)
        val dir = File(cacheDir, "gallery").also { it.mkdirs() }
        runCatching { File(dir, "registry.json").writeText(GalleryRun.registryJson().toString(1)) }
        val resume = intent.getBooleanExtra("resume", false)
        val runAll = resume || intent.getBooleanExtra("runall", false)
        if (runAll) GalleryRun.start(this, dir, intent, resume)
        val screen = intent.getStringExtra("screen")?.let { GalleryRegistry.find(it) }
        val config = intent.getStringExtra("config")?.let { GalleryConfig.parse(it) }
        setContent {
            val fakes = remember { Fakes(this) }
            if (runAll) RunAll(fakes)
            else Browser(fakes, screen, config)
        }
    }
}

/** The state of a run, kept in statics and files so a crash can be recorded and the run resumed in the next process. */
object GalleryRun {
    lateinit var dir: File
    var plan: List<Pair<String, String>> = emptyList()
    @Volatile var index = 0
    @Volatile var lastProgress = 0L
    @Volatile var finished = false
    private lateinit var appCtx: Context

    fun registryJson(): JSONArray = JSONArray().also { a ->
        for (s in GalleryRegistry.screens) a.put(JSONObject().put("id", s.id).put("group", s.group).put("title", s.title).put("board", s.board).put("source", s.source).put("fake", s.fake).put("capture", s.capture.name))
    }

    private fun matches(id: String, filters: List<String>) = filters.isEmpty() || filters.any { f -> if (f.endsWith(".") || f.endsWith("*")) id.startsWith(f.trimEnd('*')) else id == f }

    fun start(ctx: Context, dir: File, intent: Intent, resume: Boolean) {
        this.dir = dir; appCtx = ctx.applicationContext
        if (resume && File(dir, "run.json").isFile) {
            val a = JSONArray(File(dir, "run.json").readText())
            plan = List(a.length()) { a.getString(it).split('|').let { p -> p[0] to p[1] } }
            index = File(dir, "cursor").takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() ?: 0
        } else {
            dir.listFiles()?.filter { it.isFile && (it.extension == "png" || it.name in setOf("results.jsonl", "report.json", "cursor", "run.json")) }?.forEach { it.delete() }
            val filters = intent.getStringExtra("screens")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val cfgArg = intent.getStringExtra("configs") ?: "quick"
            val configs = when (cfgArg) { "all" -> GalleryConfig.all; "quick" -> GalleryConfig.quick; else -> cfgArg.split(',').mapNotNull { GalleryConfig.parse(it.trim()) } }
            plan = GalleryRegistry.screens.filter { matches(it.id, filters) }.flatMap { s -> configs.filter { s.sizes == null || it.size in s.sizes }.map { s.id to it.id } }
            index = 0
            File(dir, "run.json").writeText(JSONArray(plan.map { "${it.first}|${it.second}" }).toString())
            File(dir, "cursor").writeText("0")
        }
        lastProgress = SystemClock.uptimeMillis()
        // A crash during composition ends up here: record it against the combination in flight, then continue with the next one in a new process.
        Thread.setDefaultUncaughtExceptionHandler { _, e -> failAndRestart("crash", e.stackTraceToString().take(6000)) }
        // A hang (infinite layout, a stuck main thread) cannot be caught from the main thread, so a watchdog thread does it.
        Thread({
            while (!finished) {
                Thread.sleep(2000)
                if (!finished && SystemClock.uptimeMillis() - lastProgress > 25_000) {
                    failAndRestart("hang", android.os.Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "  at $it" }.take(6000))
                }
            }
        }, "gallery-watchdog").apply { isDaemon = true }.start()
    }

    @Synchronized fun append(o: JSONObject) { File(dir, "results.jsonl").appendText(o.toString() + "\n") }

    private fun result(i: Int, status: String, ms: Long, issues: JSONArray, trace: String?, png: String?): JSONObject {
        val (s, c) = plan[i]
        return JSONObject().put("screen", s).put("config", c).put("status", status).put("firstFrameMs", ms).put("issues", issues)
            .put("png", png ?: JSONObject.NULL).put("trace", trace ?: JSONObject.NULL)
    }

    fun record(i: Int, status: String, ms: Long, issues: List<Issue>, png: String?) {
        val arr = JSONArray(); issues.forEach { arr.put(JSONObject().put("kind", it.kind).put("severity", it.severity).put("text", it.text).put("detail", it.detail)) }
        append(result(i, status, ms, arr, null, png))
        File(dir, "cursor").writeText((i + 1).toString())
        lastProgress = SystemClock.uptimeMillis()
    }

    @Synchronized private fun failAndRestart(kind: String, trace: String) {
        if (finished) return
        val i = index
        if (i < plan.size) { append(result(i, kind, -1, JSONArray(), trace, null)); File(dir, "cursor").writeText((i + 1).toString()) }
        runCatching { appCtx.startActivity(Intent(appCtx, GalleryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("resume", true)) }
        Process.killProcess(Process.myPid())
    }

    fun finish(ctx: Context) {
        finished = true
        val rows = File(dir, "results.jsonl").takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() }.orEmpty().map { JSONObject(it) }
        val scale = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        fun count(s: String) = rows.count { it.getString("status") == s }
        val summary = JSONObject().put("total", rows.size).put("ok", count("ok")).put("crash", count("crash")).put("hang", count("hang")).put("slow", count("slow"))
            .put("withIssues", rows.count { it.getJSONArray("issues").length() > 0 }).put("animatorScale", scale.toDouble())
            .put("device", android.os.Build.MODEL).put("sdk", android.os.Build.VERSION.SDK_INT)
        File(dir, "report.json").writeText(JSONObject().put("summary", summary).put("results", JSONArray(rows)).toString(1))
    }
}

// ---------------------------------------------------------------------------------------------------------------- run all

private const val SETTLE_MS = 450L
private const val SCRIPT_SETTLE_MS = 400L
private const val SLOW_MS = 500L

@Composable
private fun RunAll(fakes: Fakes) {
    val ctx = LocalContext.current
    val plan = GalleryRun.plan
    var index by remember { mutableIntStateOf(GalleryRun.index) }
    if (index >= plan.size) {
        LaunchedEffect(Unit) { GalleryRun.finish(ctx) }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { Text("DONE ${plan.size} combinations", color = Color.White) }
        return
    }
    val screen = GalleryRegistry.find(plan[index].first)
    val cfg = GalleryConfig.parse(plan[index].second)
    if (screen == null || cfg == null) { LaunchedEffect(index) { GalleryRun.record(index, "crash", -1, emptyList(), null); index++ }; return }
    GalleryRun.index = index
    val handle = remember(index) { StageHandle() }
    val t0 = remember(index) { SystemClock.uptimeMillis() }
    Box(Modifier.fillMaxSize().background(Color(0xFF202020))) {
        key(index) { GalleryStage(screen, cfg, fakes, handle, Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)) }
        Text("${index + 1}/${plan.size} ${screen.id} ${cfg.id}", color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomStart).background(Color(0xAA000000)).padding(4.dp))
    }
    LaunchedEffect(index) {
        androidx.compose.runtime.withFrameNanos { }
        val firstFrame = SystemClock.uptimeMillis() - t0
        GalleryRun.lastProgress = SystemClock.uptimeMillis()
        delay(SETTLE_MS)
        screen.script?.let { s -> s(Analysis.script(handle)); delay(SCRIPT_SETTLE_MS) }
        val density = renderDensity(cfg.size)
        val issues = runCatching { Analysis.check(handle, density) }.getOrElse { listOf(Issue("analysis", "info", "check failed: ${it.message}")) }
        var png: String? = null
        if (screen.capture == Capture.Layer) {
            png = "${screen.id}__${cfg.id}.png"
            val ok = runCatching {
                val bmp = handle.layer!!.toImageBitmap().asAndroidBitmap()
                withContext(Dispatchers.IO) { File(GalleryRun.dir, png!!).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            }.isSuccess
            if (!ok) png = null
        }
        GalleryRun.record(index, if (firstFrame > SLOW_MS && index > 0) "slow" else "ok", firstFrame, issues, png)
        index++
    }
}

// ---------------------------------------------------------------------------------------------------------------- browser

@Composable
private fun Browser(fakes: Fakes, initialScreen: GalleryScreen?, initialConfig: GalleryConfig?) {
    val screens = GalleryRegistry.screens
    var current by remember { mutableIntStateOf(initialScreen?.let { screens.indexOf(it) } ?: -1) }
    var configIdx by remember { mutableIntStateOf(initialConfig?.let { GalleryConfig.all.indexOf(it) }?.takeIf { it >= 0 } ?: 0) }
    Column(Modifier.fillMaxSize().background(Color(0xFF202020)).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF333333)).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn("list") { current = -1 }
            Btn("< prev") { if (current > 0) current-- }
            Btn("next >") { if (current < screens.lastIndex) current++ }
            Btn("cfg >") { configIdx = (configIdx + 1) % GalleryConfig.all.size }
            val cfg = GalleryConfig.all[configIdx]
            Text(if (current >= 0) "${screens[current].id}  ${cfg.id}" else "${screens.size} screens", color = Color.White, fontSize = 12.sp, maxLines = 2)
        }
        if (current < 0) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(screens.size) { i ->
                    val s = screens[i]
                    Text("${s.group}  ·  ${s.id}  ·  ${s.title}", color = Color.White, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable { current = i }.padding(horizontal = 10.dp, vertical = 10.dp))
                }
            }
        } else {
            val screen = screens[current]
            val cfg = GalleryConfig.all[configIdx]
            val handle = remember(current, configIdx) { StageHandle() }
            // Same scripted taps as the run-all mode, so a screen opened by hand (or by deep link) shows the same state as its PNG.
            LaunchedEffect(current, configIdx) { delay(700); screen.script?.let { s -> s(Analysis.script(handle)) } }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val d = LocalDensity.current
                val stageW = cfg.size.wDp * renderDensity(cfg.size); val stageH = cfg.size.hDp * renderDensity(cfg.size)
                val scale = minOf(constraints.maxWidth / stageW, constraints.maxHeight / stageH).coerceAtMost(1f)
                Box(Modifier.size(with(d) { (stageW * scale).toDp() }, with(d) { (stageH * scale).toDp() }).clipToBounds()) {
                    key(current, configIdx) {
                        GalleryStage(screen, cfg, fakes, handle, Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                            .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f) })
                    }
                }
            }
        }
    }
}

@Composable private fun Btn(label: String, onClick: () -> Unit) =
    Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.background(Color(0xFF555555)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp))
