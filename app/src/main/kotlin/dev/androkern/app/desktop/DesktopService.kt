package dev.androkern.app.desktop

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
import dev.androkern.app.terminal.TerminalSessions
import dev.androkern.installer.Layout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Foreground service that owns the desktop: the compositor and the guest session live as long as it does, so the
 * desktop survives the activity. Stops itself when the desktop stops or fails (the failure stays readable in [Desktop.state]).
 */
class DesktopService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Desktop", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground must follow startForegroundService promptly, whatever the intent says.
        startForeground(NOTIFICATION_ID, notification("Starting the desktop…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (intent?.action == ACTION_STOP) { Desktop.runner.stop(); finish(); return START_NOT_STICKY }
        val layout = Desktop.layout
        val account = layout?.let { TerminalSessions.account(it) }
        if (layout == null || account == null) {
            // Nothing to run (no base system); report it like any other failure.
            Desktop.runner.start(File("/nonexistent")) { throw IllegalStateException("No Debian is installed yet.") }
        } else {
            val factory = Desktop.guestFactory
            Desktop.runner.start(File(layout.rootfs, "tmp/xdg")) { factory(this, layout, account.user) }
        }
        layout?.let { dev.androkern.app.audio.AudioBridge.acquire(this, it, "desktop") }
        watch()
        return START_NOT_STICKY // a desktop cannot survive process death, so there is nothing to restart
    }

    private fun watch() {
        watching?.cancel()
        watching = scope.launch {
            while (true) {
                when (val s = Desktop.state.value) {
                    DesktopState.Running -> {
                        val stats = Desktop.host.stats()
                        Desktop.stats.value = stats
                        notify(if (stats.isBlank()) "Desktop running" else "Desktop running · $stats")
                    }
                    DesktopState.Starting -> {}
                    DesktopState.Stopped, is DesktopState.Failed -> { Desktop.stats.value = ""; finish(); return@launch }
                }
                delay(2000)
            }
        }
    }

    private fun finish() {
        dev.androkern.app.audio.AudioBridge.release("desktop")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notify(text: String) = getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))

    override fun onDestroy() {
        dev.androkern.app.audio.AudioBridge.release("desktop")
        scope.cancel()
        // Never leave a guest or compositor running without the service that keeps the process alive.
        if (Desktop.state.value is DesktopState.Running || Desktop.state.value is DesktopState.Starting) Desktop.runner.stop()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_OPEN_DESKTOP, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 2,
            Intent(this, DesktopService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("AndroKern desktop")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop desktop", stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "desktop"
        private const val NOTIFICATION_ID = 2
        const val ACTION_STOP = "dev.androkern.action.STOP_DESKTOP"
        const val EXTRA_OPEN_DESKTOP = "dev.androkern.extra.OPEN_DESKTOP"

        /** Starts (or retries) the desktop for the installation at [layout]. */
        fun start(context: Context, layout: Layout) {
            Desktop.layout = layout
            Desktop.wm = WmChoice.resolve(context)
            Desktop.host.innerWm = Desktop.wm == WmChoice.INNER
            context.startForegroundService(Intent(context, DesktopService::class.java))
        }

        fun stop(context: Context) {
            // Stop directly so the UI updates at once, then let the service clean up its notification.
            Desktop.runner.stop()
            context.startService(Intent(context, DesktopService::class.java).setAction(ACTION_STOP))
        }
    }
}
