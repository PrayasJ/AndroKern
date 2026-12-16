package dev.androkern.app.keeprunning

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The only file that touches the Shizuku API. Every call is wrapped so a missing, stopped or dying Shizuku
 * shows up as a state or a failed outcome, never a crash. See docs/PHASE7-SHIZUKU.md.
 */
object ShizukuFixBridge {
    const val PKG = "moe.shizuku.privileged.api"
    const val REQUEST_CODE = 7001

    fun installed(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(PKG, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false } catch (_: Throwable) { false }

    /** Second value: the user chose "deny and don't ask again", so a new request would not show a prompt. */
    fun availability(ctx: Context): Pair<ShizukuAvail, Boolean> {
        if (!installed(ctx)) return ShizukuAvail.NotInstalled to false
        return try {
            when {
                !Shizuku.pingBinder() -> ShizukuAvail.Stopped to false
                Shizuku.isPreV11() -> ShizukuAvail.TooOld to false
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuAvail.Granted to false
                else -> ShizukuAvail.NeedsPermission to Shizuku.shouldShowRequestPermissionRationale()
            }
        } catch (_: Throwable) { ShizukuAvail.Stopped to false }
    }

    fun requestPermission(): Boolean = try { Shizuku.requestPermission(REQUEST_CODE); true } catch (_: Throwable) { false }

    fun openShizuku(ctx: Context): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(PKG) ?: return false
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true
    }

    /** Calls [onChange] when Shizuku starts, stops, or the permission answer arrives. Returns the removal function. */
    fun listen(onChange: () -> Unit): () -> Unit {
        val a = Shizuku.OnBinderReceivedListener { onChange() }
        val b = Shizuku.OnBinderDeadListener { onChange() }
        val c = Shizuku.OnRequestPermissionResultListener { _, _ -> onChange() }
        val remove: () -> Unit = {
            runCatching { Shizuku.removeBinderReceivedListener(a); Shizuku.removeBinderDeadListener(b); Shizuku.removeRequestPermissionResultListener(c) }
        }
        return try {
            Shizuku.addBinderReceivedListener(a); Shizuku.addBinderDeadListener(b); Shizuku.addRequestPermissionResultListener(c)
            remove
        } catch (_: Throwable) { {} }
    }

    /** Binds the user service, runs [block] with a [Shell] that talks to it, then unbinds and stops the service. Blocking: call off the main thread. */
    fun <T> withShell(ctx: Context, block: (Shell) -> T): T {
        val args = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, ShizukuFixService::class.java.name))
            .processNameSuffix("phantom").daemon(false).version(1).tag("androkern-phantom-fix")
        val latch = CountDownLatch(1)
        var svc: IShizukuShell? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
                if (b != null && b.pingBinder()) svc = IShizukuShell.Stub.asInterface(b)
                latch.countDown()
            }
            override fun onServiceDisconnected(n: ComponentName?) { svc = null }
        }
        try {
            Shizuku.bindUserService(args, conn)
            if (!latch.await(10, TimeUnit.SECONDS) || svc == null) throw IllegalStateException("Shizuku did not start the helper in time")
            val s = svc!!
            return block { argv ->
                try { ShellResult.decode(s.exec(argv.toTypedArray())) } catch (e: Exception) { ShellResult(-1, "Shizuku: connection lost (${e.javaClass.simpleName})") }
            }
        } finally {
            runCatching { Shizuku.unbindUserService(args, conn, true) }
        }
    }
}
