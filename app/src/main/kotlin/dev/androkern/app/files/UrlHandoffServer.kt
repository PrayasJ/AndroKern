package dev.androkern.app.files

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import dev.androkern.installer.Layout
import dev.androkern.installer.files.UrlHandoff
import dev.androkern.installer.guest.DesktopSession
import java.io.File

/**
 * Listens on a unix socket in the rootfs for the guest's link hand-off (only while the setting is on). Every request is
 * validated by [UrlHandoff] (http/https only), must come from our own uid, and is rate limited. The URL is never logged.
 * With the app in the foreground the browser opens directly; in the background Android forbids starting activities, so
 * a notification the user taps is posted instead (and when notifications are off the guest gets an error and falls back).
 */
object UrlHandoffServer {
    private val lock = Any()
    private var socket: LocalSocket? = null
    private var server: LocalServerSocket? = null
    private var path: File? = null
    @Volatile private var lastOpenAt = 0L
    private const val CHANNEL = "link-handoff"

    fun start(context: Context, layout: Layout): Unit = synchronized(lock) {
        if (server != null) return
        val app = context.applicationContext
        val file = UrlHandoff.socketFile(DesktopSession.prepareSocketDir(layout))
        file.delete()
        try {
            val s = LocalSocket().also { it.bind(LocalSocketAddress(file.path, LocalSocketAddress.Namespace.FILESYSTEM)) }
            socket = s; server = LocalServerSocket(s.fileDescriptor); path = file
        } catch (_: Exception) { stop(); return }
        val srv = server!!
        Thread({
            while (true) {
                val c = try { srv.accept() } catch (_: Exception) { break }
                try { c.soTimeout = 3000; handle(app, c) } catch (_: Exception) {} finally { runCatching { c.close() } }
            }
        }, "androkern-url-handoff").apply { isDaemon = true }.start()
    }

    fun stop(): Unit = synchronized(lock) {
        runCatching { server?.close() }; runCatching { socket?.close() }
        path?.delete(); server = null; socket = null; path = null
    }

    private fun handle(app: Context, c: LocalSocket) {
        val reply = { s: String -> c.outputStream.write("$s\n".toByteArray()); c.outputStream.flush(); Unit }
        if (c.peerCredentials.uid != android.os.Process.myUid()) return reply("ERR denied")
        val line = readLine(c) ?: return reply("ERR bad request")
        val url = when (val p = UrlHandoff.parseRequest(line)) {
            is UrlHandoff.Parsed.Open -> p.url
            is UrlHandoff.Parsed.Rejected -> return reply("ERR ${p.reason}")
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastOpenAt < UrlHandoff.MIN_INTERVAL_MS) return reply("ERR too many requests")
        lastOpenAt = now
        reply(if (deliver(app, url)) "OK" else "ERR app is in the background")
    }

    /** One request line, at most [UrlHandoff.MAX_LINE] + a little; null when it is longer or not terminated. */
    private fun readLine(c: LocalSocket): String? {
        val buf = java.io.ByteArrayOutputStream()
        val input = c.inputStream
        while (buf.size() <= UrlHandoff.MAX_LINE + 8) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return buf.toString(Charsets.UTF_8.name())
            buf.write(b)
        }
        return null
    }

    private fun foreground(app: Context): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun deliver(app: Context, url: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (foreground(app)) return try { app.startActivity(view); true } catch (_: Exception) { false }
        val nm = app.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return false
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Links from Linux", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(app, 0, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // The host name only; the full link may carry tokens and stays out of the notification shade.
        val host = Uri.parse(url).host ?: "a link"
        nm.notify(0x4c4b, android.app.Notification.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Open link from Linux").setContentText(host).setContentIntent(pi).setAutoCancel(true).build())
        return true
    }
}
