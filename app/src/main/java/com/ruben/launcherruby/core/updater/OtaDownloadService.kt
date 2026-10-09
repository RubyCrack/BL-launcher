package com.ruben.launcherruby.core.updater

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ruben.launcherruby.ui.activities.SettingsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal class OtaDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val restartGate = OtaDownloadRestartGate()
    private var downloadJob: Job? = null
    private var latestStartId = 0
    private var lastNotified = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val digest = intent?.getStringExtra(EXTRA_SHA256)
        if (intent?.action != ACTION_START || digest == null ||
            OtaUpdater.state.value.release?.sha256 != digest) {
            if (downloadJob?.isActive != true) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (downloadJob?.isActive == true) {
            restartGate.onStartWhileActive(digest, OtaUpdater.state.value.phase)
            return START_NOT_STICKY
        }
        launchDownload(digest)
        return START_NOT_STICKY
    }

    private fun launchDownload(digest: String) {
        try {
            createChannel()
            lastNotified = -1
            startForeground(NOTIFICATION_ID, notification(0))
        } catch (failure: Exception) {
            OtaUpdater.reportDownloadFailure(digest, failure.message ?: "No se pudo iniciar la descarga")
            downloadJob = null
            stopSelf(latestStartId)
            return
        }
        downloadJob = scope.launch {
            try {
                OtaUpdater.download(applicationContext, digest) { percent ->
                    if (percent != lastNotified && (percent % 5 == 0 || percent == 100)) {
                        lastNotified = percent
                        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                            .notify(NOTIFICATION_ID, notification(percent))
                    }
                }
            } catch (failure: Exception) {
                OtaUpdater.reportDownloadFailure(digest, failure.message ?: "No se pudo descargar el APK")
            } finally {
                val pending = restartGate.takeAfterCompletion(OtaUpdater.state.value.phase)
                if (pending != null) {
                    launchDownload(pending)
                } else {
                    downloadJob = null
                    stopSelf(latestStartId)
                }
            }
        }
    }

    override fun onDestroy() {
        if (downloadJob?.isActive == true) OtaUpdater.pauseActiveDownload()
        downloadJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Actualización de BlackBird", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(percent: Int): Notification {
        val settings = Intent(this, SettingsActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, settings,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Actualización de BlackBird")
            .setContentText("Descargando APK: $percent %")
            .setContentIntent(pending)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, false)
            .build()
    }

    companion object {
        const val ACTION_START = "com.ruben.launcherruby.updater.START"
        const val EXTRA_SHA256 = "sha256"
        private const val CHANNEL_ID = "ota_download"
        private const val NOTIFICATION_ID = 3207
    }
}
