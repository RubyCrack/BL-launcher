package com.ruben.launcherruby.core.updater

import android.app.Service
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal class OtaDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val restartGate = OtaDownloadRestartGate()
    private var downloadJob: Job? = null
    private var latestStartId = 0
    @Volatile private var lastNotified = -1
    private var destroyed = false
    private var foregroundActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureForeground(progress: Int) {
        OtaUpdateNotifications.createChannel(this)
        startForeground(OtaUpdateNotifications.PROGRESS_ID, OtaUpdateNotifications.download(this, progress))
        foregroundActive = true
    }

    private fun exitForeground() {
        if (foregroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundActive = false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val digest = intent?.getStringExtra(EXTRA_SHA256)
        // Satisfy startForegroundService() unconditionally before any early exit on API 28.
        try {
            if (!foregroundActive) ensureForeground(OtaUpdater.state.value.progress)
        } catch (failure: Exception) {
            digest?.let { OtaUpdater.reportDownloadFailure(it, failure.message ?: "No se pudo iniciar la descarga") }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START || digest == null ||
            OtaUpdater.state.value.release?.sha256 != digest ||
            OtaUpdater.isPausedBeforeStart(digest)) {
            digest?.let(OtaUpdater::clearPendingDownload)
            if (downloadJob?.isActive != true) {
                exitForeground()
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        if (downloadJob?.isActive == true) {
            if (!restartGate.onStartWhileActive(digest, OtaUpdater.state.value.phase)) {
                OtaUpdater.clearPendingDownload(digest)
            }
            return START_NOT_STICKY
        }
        launchDownload(digest)
        return START_NOT_STICKY
    }

    private fun launchDownload(digest: String) {
        try {
            if (!foregroundActive) ensureForeground(OtaUpdater.state.value.progress)
            OtaUpdateNotifications.clearStatus(this)
            lastNotified = -1
        } catch (failure: Exception) {
            OtaUpdater.reportDownloadFailure(digest, failure.message ?: "No se pudo iniciar la descarga")
            OtaUpdateNotifications.showStatus(applicationContext, OtaUpdater.state.value)
            downloadJob = null
            exitForeground()
            stopSelf(latestStartId)
            return
        }
        downloadJob = scope.launch {
            try {
                OtaUpdater.download(applicationContext, digest) { percent ->
                    if (percent != lastNotified && (percent % 5 == 0 || percent == 100)) {
                        lastNotified = percent
                        OtaUpdateNotifications.updateProgress(applicationContext, percent)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                OtaUpdater.reportDownloadFailure(digest, failure.message ?: "No se pudo descargar el APK")
            } finally {
                val pending = restartGate.takeAfterCompletion(OtaUpdater.state.value.phase)
                if (pending != null && !destroyed && !OtaUpdater.isPausedBeforeStart(pending)) {
                    launchDownload(pending)
                } else {
                    pending?.let(OtaUpdater::clearPendingDownload)
                    downloadJob = null
                    exitForeground()
                    OtaUpdateNotifications.showStatus(applicationContext, OtaUpdater.state.value)
                    stopSelf(latestStartId)
                }
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        restartGate.clear()?.let(OtaUpdater::clearPendingDownload)
        if (downloadJob?.isActive == true) OtaUpdater.pauseActiveDownload()
        downloadJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ruben.launcherruby.updater.START"
        const val EXTRA_SHA256 = "sha256"
    }
}
