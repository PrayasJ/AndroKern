package dev.androkern.app.gallery

import android.content.Context
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import com.termux.terminal.TerminalSession
import dev.androkern.app.migrate.DeviceDiscovery
import dev.androkern.app.migrate.Found
import dev.androkern.app.migrate.MigrateController
import dev.androkern.app.migrate.MigrateUi
import dev.androkern.app.setup.AddonController
import dev.androkern.app.setup.BackupController
import dev.androkern.app.setup.InstallController
import dev.androkern.app.setup.WelcomeState
import dev.androkern.app.terminal.AkSessionClient
import dev.androkern.app.terminal.GuestAccount
import dev.androkern.app.terminal.Tab
import dev.androkern.installer.CheckResult
import dev.androkern.installer.Layout
import dev.androkern.installer.Report
import dev.androkern.installer.Status
import java.io.File
import java.io.RandomAccessFile

/**
 * Sets the state behind a Compose `var x by mutableStateOf(..); private set` of a real controller. The controllers keep their state
 * private so screens cannot change it; the gallery wants every state without running the installer, the network or a worker
 * thread, so it writes the delegate directly. Only ever used on controllers built over the sandbox layout.
 */
@Suppress("UNCHECKED_CAST")
fun Any.poke(name: String, value: Any?) {
    var c: Class<*>? = javaClass
    while (c != null) {
        val f = try { c.getDeclaredField("$name\$delegate") } catch (_: NoSuchFieldException) { null }
        if (f != null) {
            f.isAccessible = true
            when (val d = f.get(this)) {
                is MutableState<*> -> (d as MutableState<Any?>).value = value
                is MutableLongState -> d.longValue = value as Long
                is MutableIntState -> d.intValue = value as Int
                else -> error("$name on ${javaClass.name} is not Compose state: ${d?.javaClass}")
            }
            return
        }
        c = c.superclass
    }
    error("no state '$name' on ${javaClass.name}")
}

private object NoDiscovery : DeviceDiscovery {
    override fun announce(deviceName: String, port: Int) {}
    override fun startBrowsing(onChange: (List<Found>) -> Unit) {}
    override fun stop() {}
}

/** Fake data shared by every screen. The data root is a sandbox under the app's cache, never `filesDir`. */
class Fakes(val ctx: Context) {
    val layout: Layout = Layout(File(ctx.cacheDir, "gallery/sandbox")).also { l ->
        runCatching { l.ensure() }
        // Sparse files give the storage card believable sizes without using disk.
        fun sparse(dir: File, name: String, bytes: Long) = runCatching { dir.mkdirs(); RandomAccessFile(File(dir, name), "rw").use { it.setLength(bytes) } }
        sparse(l.runtimeRoot, "blob", 140L shl 20); sparse(l.rootfs, "blob", 1_450L shl 20); sparse(l.home, "blob", 380L shl 20)
    }
    val account = GuestAccount("prayas", "zsh")
    val debianVersion = "13"

    val reportOk = Report(listOf(
        CheckResult("Data layout", Status.OK, "all folders present"), CheckResult("proot", Status.OK, "runs, 5.4.0"),
        CheckResult("Debian root", Status.OK, "Debian 13 (trixie), arm64"), CheckResult("Free space", Status.OK, "11.2 GB free"),
        CheckResult("Compositor", Status.OK, "library loads"), CheckResult("Vulkan", Status.OK, "Adreno 740 (Turnip capable)"),
    ))
    val reportWarn = Report(reportOk.results + CheckResult("Background limit", Status.WARN, "Android may stop background processes beyond 32 (max_phantom_processes)"))
    val reportFail = Report(reportWarn.results + CheckResult("Stale locks", Status.FAIL, "a very long detail line that goes on and on to see how the checks list wraps when the explanation is much longer than one line on a narrow phone screen"))

    private var tabIds = 0
    fun tab(title: String): Tab {
        val client = AkSessionClient(ctx.applicationContext)
        return Tab(++tabIds, title, TerminalSession("/system/bin/true", "/", arrayOf(), arrayOf(), 100, client), client)
    }
    fun tabs(n: Int) = List(n) { tab("zsh ${it + 1}") }

    // ---- controllers over the sandbox, with state poked in
    fun install(f: InstallController.() -> Unit = {}) = InstallController(ctx, layout).apply(f)
    fun addon(f: AddonController.() -> Unit = {}) = AddonController(ctx, layout).apply(f)
    fun backup(f: BackupController.() -> Unit = {}) = BackupController(ctx, layout).apply(f)
    fun welcome(notifications: Boolean, battery: Boolean, freeMb: Long) =
        WelcomeState(ctx, layout, 450).also { it.poke("notifications", notifications); it.poke("battery", battery); it.poke("freeMb", freeMb) }
    fun migrate(ui: MigrateUi) = MigrateController(ctx, layout, NoDiscovery).also { it.poke("ui", ui) }
}
