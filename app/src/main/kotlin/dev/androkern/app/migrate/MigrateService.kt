package dev.androkern.app.migrate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import dev.androkern.app.MainActivity

/**
 * Keeps the process, the Wi-Fi radio and the CPU awake while a device-to-device transfer runs, so it survives the screen
 * turning off. Started when pairing begins and stopped when the transfer ends. Locks are time-limited as a safety net.
 * UNVERIFIED ON DEVICE (Wi-Fi sleep policy and OEM battery savers can still interfere: see docs/PHASE7C-MIGRATE.md).
 */
class MigrateService : Service() {
    private var wifi: WifiManager.WifiLock? = null
    private var cpu: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Moving to another device", NotificationManager.IMPORTANCE_LOW))
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "androkern:migrate").apply { setReferenceCounted(false); acquire() }
        cpu = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "androkern:migrate").apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "Transferring…"
        val pct = intent?.getIntExtra(EXTRA_PERCENT, -1) ?: -1
        startForeground(NOTIFICATION_ID, notification(text, pct), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        return START_NOT_STICKY // a transfer cannot outlive its process; it resumes by offset after a new pairing
    }

    override fun onDestroy() {
        runCatching { wifi?.release() }; runCatching { cpu?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    private fun notification(text: String, pct: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Moving to another device")
            .setContentText(text).setContentIntent(open).setOngoing(true).apply { if (pct >= 0) setProgress(100, pct, false) }.build()
    }

    companion object {
        private const val CHANNEL = "migrate"
        private const val NOTIFICATION_ID = 7003
        private const val ACTION_STOP = "dev.androkern.migrate.STOP"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_PERCENT = "pct"

        /** Starts the service or refreshes its notification text and progress ([percent] below 0 means no bar). */
        fun update(context: Context, text: String, percent: Int = -1) {
            runCatching { context.startForegroundService(Intent(context, MigrateService::class.java).putExtra(EXTRA_TEXT, text).putExtra(EXTRA_PERCENT, percent)) }
        }
        fun stop(context: Context) { runCatching { context.startService(Intent(context, MigrateService::class.java).setAction(ACTION_STOP)) } }
    }
}
