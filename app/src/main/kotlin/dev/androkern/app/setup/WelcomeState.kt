package dev.androkern.app.setup

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.androkern.installer.Layout

/**
 * What the welcome screen shows and asks for: notifications (Android needs one while a session runs), battery (background use
 * for long installs) and free storage. [refresh] re-reads everything; call it when the activity resumes and after a request.
 * Requests are lambdas set by the activity ([requestNotifications] uses its permission launcher).
 */
class WelcomeState(context: Context, private val layout: Layout, val needMb: Int) {
    private val app = context.applicationContext

    var notifications by mutableStateOf(notificationsGranted()); private set
    var battery by mutableStateOf(batteryUnrestricted()); private set
    var freeMb by mutableStateOf(freeMb()); private set

    var requestNotifications: () -> Unit = {}

    val storageEnough: Boolean get() = SetupModel.storageEnough(freeMb, needMb.toLong())

    fun refresh() { notifications = notificationsGranted(); battery = batteryUnrestricted(); freeMb = freeMb() }

    /** Opens Android's battery optimisation list (no extra permission needed; the user picks AndroKern there). */
    fun requestBattery(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun notificationsGranted() = Build.VERSION.SDK_INT < 33 ||
        app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun batteryUnrestricted() = runCatching { (app.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(app.packageName) }.getOrDefault(false)

    private fun freeMb() = layout.root.usableSpace / (1024 * 1024)
}

/** Opens Android's storage settings so the user can free space (falls back to the main settings list). */
fun openStorageSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
