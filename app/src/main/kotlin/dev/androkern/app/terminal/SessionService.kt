package dev.androkern.app.terminal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import dev.androkern.app.MainActivity

/**
 * Foreground service that keeps the process (and so the shells) alive while terminal tabs are open.
 * The notification shows the number of sessions, opens the app when tapped, and has a "Close all" action that
 * hangs up every session cleanly. The service stops itself when the last tab is gone.
 */
class SessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Terminal sessions", NotificationManager.IMPORTANCE_LOW))
        SessionRegistry.onChanged = { refresh() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground must follow startForegroundService promptly, whatever the intent says.
        startForeground(NOTIFICATION_ID, notification(SessionRegistry.tabs.size), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (intent?.action == ACTION_CLOSE_ALL) SessionRegistry.closeAll()
        if (SessionRegistry.tabs.isEmpty()) stopSelf()
        return START_NOT_STICKY // sessions cannot survive process death, so there is nothing to restart
    }

    private fun refresh() {
        val n = SessionRegistry.tabs.size
        if (n == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(n))
    }

    override fun onDestroy() {
        SessionRegistry.onChanged = null
        super.onDestroy()
    }

    private fun notification(count: Int): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val close = PendingIntent.getService(this, 1,
            Intent(this, SessionService::class.java).setAction(ACTION_CLOSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(dev.androkern.app.R.drawable.ic_stat_androkern)
            .setColor(0xFF3DDC97.toInt())
            .setContentTitle("Terminal")
            .setContentText(if (count == 1) "1 session" else "$count sessions")
            .setSubText("AndroKern")
            .setCategory(Notification.CATEGORY_SERVICE)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Close all", close).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "sessions"
        private const val NOTIFICATION_ID = 1
        const val ACTION_CLOSE_ALL = "dev.androkern.action.CLOSE_ALL"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, SessionService::class.java))
        }
    }
}
