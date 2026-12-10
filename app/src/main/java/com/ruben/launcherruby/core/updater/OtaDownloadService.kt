package com.ruben.launcherruby.core.updater

import android.app.Service
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class OtaDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val restartGate = OtaDownloadRestartGate()
    private var activeAttempt: OtaDownloadAttempt? = null
    private var latestStartId = 0
    private var foregroundActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    private fun enterForeground(notificationId: Int, progress: Int) {
        OtaUpdateNotifications.createChannel(this)
        startForeground(notificationId, OtaUpdateNotifications.download(this, progress))
    }

    private fun exitForeground() {
        if (!foregroundActive) return
        if (progressOwner === this) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            progressOwner = null
        } else {
            stopForeground(STOP_FOREGROUND_DETACH)
        }
        foregroundActive = false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val digest = intent?.getStringExtra(EXTRA_SHA256)
        val accepted = intent?.action == ACTION_START && digest != null &&
            acceptCurrent(OtaDownloadAttempt(digest, intent.getLongExtra(EXTRA_GENERATION, -1L)))
        if (!accepted && activeAttempt == null) stopWithoutDownload()
        return START_NOT_STICKY
    }

    private fun acceptCurrent(attempt: OtaDownloadAttempt): Boolean {
        if (activeAttempt == attempt) return true
        var accepted = false
        var startProgress: Int? = null
        var pausedSnapshot: OtaState? = null
        attempt.withCurrentState { current ->
            val paused = OtaUpdater.isPausedBeforeStart(attempt.digest)
            if (!paused && !OtaUpdater.isDownloadRequested(attempt.digest)) return@withCurrentState
            accepted = true
            when {
                activeAttempt != null -> {
                    if (!restartGate.onStartWhileActive(attempt, current.phase)) {
                        OtaUpdater.clearPendingDownload(attempt.digest, attempt.generation)
                    }
                }
                paused -> pausedSnapshot = current
                else -> startProgress = current.progress
            }
        }
        pausedSnapshot?.let { current ->
            stopWithoutDownload()
            showStatus(attempt, current)
        }
        startProgress?.let { launchDownload(attempt, it) }
        return accepted
    }

    private fun stopWithoutDownload() {
        if (foregroundActive) {
            exitForeground()
        } else {
            // Android 28 requires a foreground notification even for rejected starts.
            try {
                enterForeground(REJECTED_START_NOTIFICATION_ID, 0)
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
                // The platform may reject foreground promotion before the service can stop.
            }
        }
        stopSelf(latestStartId)
    }

    private fun launchDownload(attempt: OtaDownloadAttempt, progress: Int) {
        try {
            if (progressOwner !== this) {
                enterForeground(OtaUpdateNotifications.PROGRESS_ID, progress)
                foregroundActive = true
                progressOwner = this
            }
        } catch (failure: Exception) {
            OtaUpdater.reportDownloadFailure(
                attempt.digest, attempt.generation, failure.message ?: "No se pudo iniciar la descarga"
            )
            showStatus(attempt, OtaUpdater.state.value)
            exitForeground()
            stopSelf(latestStartId)
            return
        }
        OtaUpdateNotifications.clearStatus(this)
        activeAttempt = attempt
        var lastNotified = -1
        scope.launch {
            try {
                OtaUpdater.download(applicationContext, attempt.digest, attempt.generation) { percent ->
                    if (percent % 5 == 0) scope.launch {
                        if (activeAttempt == attempt && percent != lastNotified &&
                            currentState(attempt)?.phase == OtaState.Phase.DOWNLOADING) {
                            lastNotified = percent
                            OtaUpdateNotifications.updateProgress(applicationContext, percent)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                OtaUpdater.reportDownloadFailure(
                    attempt.digest, attempt.generation, failure.message ?: "No se pudo descargar el APK"
                )
            } finally {
                if (activeAttempt == attempt) complete(attempt)
            }
        }
    }

    private fun complete(attempt: OtaDownloadAttempt) {
        activeAttempt = null
        if (restartGate.take()?.let(::acceptCurrent) == true) return
        exitForeground()
        currentState(attempt)?.let { showStatus(attempt, it) }
        stopSelf(latestStartId)
    }

    override fun onDestroy() {
        val attempt = restartGate.take() ?: activeAttempt
        activeAttempt = null
        var pausedToShow: OtaState? = null
        attempt?.withCurrentState {
            OtaUpdater.pauseActiveDownload(attempt.digest, attempt.generation)
            val paused = OtaUpdater.state.value
            if (paused.phase == OtaState.Phase.PAUSED) pausedToShow = paused
        }
        if (attempt != null) pausedToShow?.let { showStatus(attempt, it) }
        scope.cancel()
        exitForeground()
        super.onDestroy()
    }

    private fun currentState(attempt: OtaDownloadAttempt): OtaState? {
        var snapshot: OtaState? = null
        attempt.withCurrentState { snapshot = it }
        return snapshot
    }

    private fun OtaDownloadAttempt.withCurrentState(action: (OtaState) -> Unit) =
        OtaUpdater.withCurrentDownload(digest, generation, action)

    private fun showStatus(attempt: OtaDownloadAttempt, state: OtaState) {
        OtaUpdateNotifications.showStatus(applicationContext, state) {
            var current = false
            attempt.withCurrentState { current = it === state }
            current
        }
    }

    companion object {
        const val ACTION_START = "com.ruben.launcherruby.updater.START"
        const val EXTRA_SHA256 = "sha256"
        const val EXTRA_GENERATION = "generation"
        private const val REJECTED_START_NOTIFICATION_ID = 3209

        // Service lifecycle and progress notifications run on Main.
        private var progressOwner: OtaDownloadService? = null
    }
}
