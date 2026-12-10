package com.ruben.launcherruby.core.updater

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.common.AlertUtils

internal object OtaUpdateNotifications {
    const val PROGRESS_ID = 3207
    const val STATUS_ID = 3208
    private const val CHANNEL_ID = "ota_download"

    fun createChannel(context: Context) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Actualización de BlackBird", NotificationManager.IMPORTANCE_LOW))
    }

    private fun builder(context: Context): NotificationCompat.Builder {
        val intent = Intent(context, SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("settings_section", "system").putExtra("settings_tab", "update")
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setOnlyAlertOnce(true)
    }

    fun download(context: Context, percent: Int): Notification = builder(context)
        .setContentTitle("Actualización de BlackBird")
        .setContentText("Descargando APK: $percent %")
        .setOngoing(true).setProgress(100, percent, false).build()

    fun clearStatus(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(STATUS_ID)
        } catch (failure: Exception) {
            Log.w("OtaNotifications", "No se pudo retirar el aviso anterior", failure)
        }
    }

    fun updateProgress(context: Context, percent: Int) {
        try {
            NotificationManagerCompat.from(context).notify(PROGRESS_ID, download(context, percent))
        } catch (failure: Exception) {
            Log.w("OtaNotifications", "No se pudo publicar el progreso", failure)
        }
    }

    fun showStatus(context: Context, state: OtaState) = showStatus(context, state) { true }

    fun showStatus(context: Context, state: OtaState, isCurrent: () -> Boolean) {
        val release = state.release ?: return
        val (title, text) = when (state.phase) {
            OtaState.Phase.AVAILABLE -> context.getString(R.string.ota_available_title) to
                context.getString(R.string.ota_available_message, release.versionName)
            OtaState.Phase.READY -> context.getString(R.string.ota_ready_title) to
                context.getString(R.string.ota_ready_message, release.versionName)
            OtaState.Phase.PAUSED -> context.getString(R.string.ota_paused_title) to
                context.getString(R.string.ota_paused_message)
            OtaState.Phase.ERROR -> context.getString(R.string.ota_error_title) to
                context.getString(R.string.ota_error_message)
            else -> return
        }
        try {
            createChannel(context)
            val manager = NotificationManagerCompat.from(context)
            if (manager.areNotificationsEnabled()) {
                val notification = builder(context).setContentTitle(title).setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).build()
                if (isCurrent()) manager.notify(STATUS_ID, notification)
            }
        } catch (failure: Exception) {
            Log.w("OtaNotifications", "No se pudo publicar el estado", failure)
        }
        if (DrivingActionSignals.isStationary()) AlertUtils.showWhenStationary(context, text, isCurrent)
    }
}
