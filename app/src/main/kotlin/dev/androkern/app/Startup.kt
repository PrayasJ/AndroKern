package dev.androkern.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.androkern.installer.Check
import dev.androkern.installer.CheckResult
import dev.androkern.installer.BugReport
import dev.androkern.installer.LogStore
import dev.androkern.installer.Journal
import dev.androkern.installer.Layout
import dev.androkern.installer.safety.OrphanSweeper
import dev.androkern.installer.safety.ProcFsTable
import dev.androkern.installer.safety.ProcessRegistry
import dev.androkern.installer.safety.SafetyChecks
import dev.androkern.installer.safety.StartupCore
import dev.androkern.installer.Report
import dev.androkern.installer.StateStore
import dev.androkern.installer.Status
import java.io.File

/** Everything the app does before it shows any UI that could touch user data: layout, migrations, boot guard, doctor. */
class Startup(context: Context, root: File = context.applicationContext.filesDir) {
    private val appContext = context.applicationContext
    val layout = Layout(root)
    val store = StateStore.forApp(layout)
    val journal = Journal(layout.journalFile)
    val log = LogStore(File(layout.state, "logs"), sink = { level, tag, msg ->
        when (level) { 'E' -> android.util.Log.e("AndroKern", "$tag: $msg"); 'W' -> android.util.Log.w("AndroKern", "$tag: $msg"); else -> android.util.Log.i("AndroKern", "$tag: $msg") }
    })

    /** Text the user may share when something is wrong. Generated on demand, never sent automatically. */
    fun bugReport(report: Report?): String = BugReport.build(
        mapOf(
            "app" to "${BuildInfo.versionName} (${BuildInfo.versionCode})",
            "device" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "android" to "${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})",
            "abi" to android.os.Build.SUPPORTED_ABIS.joinToString(),
        ),
        report, runCatching { store.load() }.getOrNull(), log.tail(),
    )

    sealed interface Outcome {
        data class Ready(val report: Report, val bootAttempts: Int) : Outcome
        data class SafeMode(val report: Report, val bootAttempts: Int) : Outcome
        /** A newer build wrote this data: do nothing, tell the user to update the app. */
        data class TooOld(val stored: Int, val supported: Int) : Outcome
        data class Failed(val message: String, val report: Report?) : Outcome
    }

    private val registry = ProcessRegistry(layout)
    private val procs = ProcFsTable()
    private val core = StartupCore(layout, store, journal,
        extraChecks = { androidChecks() + filesChecks() + lookChecks() + guestAccountCheck() + SafetyChecks.all(layout, store, registry, procs, android.os.Process.myPid(), sessionActive = ::sessionActive) },
        log = { level, tag, msg -> when (level) { 'E' -> log.e(tag, msg); 'W' -> log.w(tag, msg); else -> log.i(tag, msg) } },
        recover = {
            // A guest that outlived the app (killed, crashed) keeps its sockets and audio pipe busy: stop what is ours and
            // not a child of this process (live sessions of this process are never touched).
            val killed = OrphanSweeper(registry, procs, android.os.Process.myPid()).sweep()
            if (killed.isNotEmpty()) log.w("recover", "stopped ${killed.size} orphan guest process(es): ${killed.joinToString { it.cmd }}")
        })

    private fun sessionActive(): Boolean =
        dev.androkern.app.desktop.Desktop.state.value.let { it is dev.androkern.app.desktop.DesktopState.Running || it is dev.androkern.app.desktop.DesktopState.Starting } ||
            dev.androkern.app.terminal.SessionRegistry.tabs.isNotEmpty()

    @Volatile private var healthyToReport = false

    /**
     * Startup itself does not mark the start healthy any more: it did so at the end of [run], before any UI or desktop code
     * had run, so a crash after startup was never counted and the crash-loop detector could never trip. It is marked after
     * the app has stayed up [HEALTHY_AFTER_MS], or when the user leaves it ([markHealthy] from onStop): a process that dies
     * in between never gets there, and that is what counts towards safe mode.
     */
    fun markHealthy() { if (healthyToReport) { healthyToReport = false; core.markHealthy() } }

    fun run(): Outcome {
        return try {
            when (val o = core.run()) {
                is StartupCore.Outcome.Ready -> {
                    if (o.recovered.isNotEmpty()) log.w("journal", "interrupted earlier: ${o.recovered.joinToString()}")
                    if (o.report.healthy) { healthyToReport = true; Handler(Looper.getMainLooper()).postDelayed({ markHealthy() }, HEALTHY_AFTER_MS) }
                    Outcome.Ready(o.report, o.bootAttempts)
                }
                is StartupCore.Outcome.SafeMode -> Outcome.SafeMode(o.report, o.bootAttempts)
                is StartupCore.Outcome.TooNew -> Outcome.TooOld(o.stored, o.supported)
                is StartupCore.Outcome.Corrupt -> Outcome.Failed("State file is corrupt: ${o.message}", null)
                is StartupCore.Outcome.MigrationFailed -> Outcome.Failed(o.message, null)
            }
        } catch (t: Throwable) {
            log.e("startup", "failed", t)
            Outcome.Failed("${t.javaClass.simpleName}: ${t.message}", null)
        }
    }

    fun leaveSafeMode() = core.leaveSafeMode()

    /** `guest-account`: ssh, sudo, and sudoers for the Linux user. Read-only; the repair itself runs after startup. */
    private fun guestAccountCheck(): List<Check> = listOf(Check {
        val s = runCatching { store.load() }.getOrNull() ?: return@Check CheckResult("guest-account", Status.OK, "no Debian account yet")
        if (s.get("install.base") != "done") return@Check CheckResult("guest-account", Status.OK, "Debian is not installed yet")
        val problems = ArrayList<String>()
        if (!File(layout.rootfs, "usr/bin/ssh").isFile) problems += "ssh is not installed"
        if (!File(layout.rootfs, "usr/bin/sudo").isFile) problems += "sudo is not installed"
        val user = s.get("account.user")
        if (user != null && !inSudoGroup(user)) problems += "$user is not in the sudo group"
        if (!File(layout.rootfs, "etc/sudoers.d/androkern").isFile) problems += "the account is not listed in sudoers"
        if (problems.isEmpty()) CheckResult("guest-account", Status.OK, "ssh is installed and the account can use sudo")
        else CheckResult("guest-account", Status.WARN, problems.joinToString("; ") + "; the next start repairs this and keeps your files")
    })

    private fun inSudoGroup(user: String): Boolean {
        val group = File(layout.rootfs, "etc/group").takeIf { it.isFile }?.readLines().orEmpty()
        val sudo = group.firstOrNull { it.startsWith("sudo:") } ?: return false
        val parts = sudo.split(':')
        if (parts.size >= 4 && user in parts[3].split(',')) return true
        val gid = parts.getOrNull(2) ?: return false
        val passwd = File(layout.rootfs, "etc/passwd").takeIf { it.isFile }?.readLines().orEmpty()
        return passwd.any { line ->
            val p = line.split(':')
            p.size >= 4 && p[0] == user && p[3] == gid
        }
    }

    /** `look-cache`: leftovers of Look Studio downloads. Quietly fine before there is a desktop (the engine needs an account). */
    private fun lookChecks(): List<Check> = listOf(Check {
        runCatching { dev.androkern.app.setup.look.LookControllers.get(appContext, layout).doctorChecks().single().run() }
            .getOrElse { CheckResult("look-cache", Status.OK, "no desktop look yet") }
    })

    private fun filesChecks(): List<Check> = dev.androkern.installer.files.FilesChecks.checks(
        { dev.androkern.app.files.FilesAccess.sharedDir(appContext) },
        { dev.androkern.app.files.FilesAccess.allFilesGranted() },
        { runCatching { dev.androkern.app.files.FilesSettings(store).allFilesWanted }.getOrDefault(false) },
    )

    /** Checks that need Android: the native libraries we ship and execute. Added to as phases land. */
    private fun androidChecks(): List<Check> = listOf(
        Check {
            val proot = File(appContext.applicationInfo.nativeLibraryDir, "libproot.so")
            if (!proot.isFile) return@Check CheckResult("proot", Status.WARN, "libproot.so is not bundled in this build")
            val p = ProcessBuilder(proot.path, "--version").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return@Check CheckResult("proot", Status.FAIL, "timed out") }
            if (p.exitValue() == 0) CheckResult("proot", Status.OK, out.lineSequence().firstOrNull { Regex("""\d+\.\d+\.\d+""").containsMatchIn(it) }?.trim() ?: "runs")
            else CheckResult("proot", Status.FAIL, "exit ${p.exitValue()}: ${out.take(120)}")
        },
        Check {
            if (!CompositorBridge.load()) CheckResult("compositor-lib", Status.WARN, "libandrokern_compositor.so is not bundled in this build")
            else CheckResult("compositor-lib", Status.OK, "version ${CompositorBridge.nativeVersion()}")
        },
    )

    private companion object { const val HEALTHY_AFTER_MS = 10_000L }
}
