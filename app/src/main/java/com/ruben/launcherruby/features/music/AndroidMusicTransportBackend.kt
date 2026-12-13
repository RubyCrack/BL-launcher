package com.ruben.launcherruby.features.music

import android.content.Context
import android.content.Intent
import android.media.session.MediaController
import android.os.Handler
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.features.music.session.MusicSessionSnapshot
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

internal class AndroidMusicTransportBackend(
    context: Context,
    private val mainHandler: Handler,
    private val activeController: () -> MediaController?,
    private val compatController: () -> MediaControllerCompat?,
    private val sessionSnapshot: () -> MusicSessionSnapshot,
    private val onRefreshRequested: () -> Unit,
    private val currentLifecycleGeneration: () -> Long,
    private val currentMediaSource: () -> Int,
    private val currentSessionToken: () -> Any?,
    private val currentProfileId: () -> String?
) : MusicTransportController.Backend {
    private val appContext = context.applicationContext

    override val shuffleMode: Int?
        get() = sessionSnapshot().shuffle

    override val repeatMode: Int?
        get() = sessionSnapshot().repeat

    override val supportsSeek: Boolean?
        get() {
            val actions = sessionSnapshot().actions ?: return null
            return actions and PlaybackStateCompat.ACTION_SEEK_TO != 0L
        }

    override fun togglePlayPause(targetPlaying: () -> Boolean): Boolean {
        val controller = activeController() ?: return false
        return runCatching {
            if (targetPlaying()) {
                controller.transportControls.play()
            } else {
                controller.transportControls.pause()
            }
            true
        }.getOrDefault(false)
    }

    override fun skipToNext() {
        runCatching {
            activeController()?.transportControls?.skipToNext()
                ?: compatController()?.transportControls?.skipToNext()
        }
    }

    override fun skipToPrevious() {
        runCatching {
            activeController()?.transportControls?.skipToPrevious()
                ?: compatController()?.transportControls?.skipToPrevious()
        }
    }

    override fun setShuffleMode(mode: Int) {
        runCatching { compatController()?.transportControls?.setShuffleMode(mode) }
    }

    override fun setRepeatMode(mode: Int) {
        runCatching { compatController()?.transportControls?.setRepeatMode(mode) }
    }

    override fun seekCommand(positionMs: Long): () -> Boolean {
        val native = activeController()
        val compat = compatController()
        return {
            runCatching {
                when {
                    native != null -> native.transportControls.seekTo(positionMs)
                    compat != null -> compat.transportControls.seekTo(positionMs)
                    else -> return@runCatching false
                }
                true
            }.getOrDefault(false)
        }
    }

    override fun seekNativeRadio(forward: Boolean) {
        // MusicTransportController only calls this route after establishing native-radio
        // validity. Capture the controller here so a later session replacement cannot receive
        // an obsolete fallback.
        nativeRadioSeekCoordinator.seek(forward, activeController())
    }

    override fun requestRefresh() = onRefreshRequested()

    private val currentRadioSeekSnapshot: () -> MusicNativeRadioSeekSnapshot = {
        val power = JancarMcuEventMonitor.state.value
        MusicNativeRadioSeekSnapshot(
            lifecycleGeneration = currentLifecycleGeneration(),
            mediaSource = currentMediaSource(),
            sessionToken = currentSessionToken(),
            profileId = currentProfileId(),
            powerAwake = power.powerAwake,
            powerRevision = power.powerRevision
        )
    }

    private val nativeRadioSeekCoordinator = MusicNativeRadioSeekCoordinator<MediaController>(
        currentSnapshot = currentRadioSeekSnapshot,
        postToMain = { callback -> mainHandler.post { callback() } },
        beginSeekFeedback = JancarRadioClient::beginSeekFeedback,
        requestSeek = JancarRadioClient::requestSeek,
        startFmService = ::startFmService,
        fallbackToController = { forward, controller ->
            controller?.transportControls?.let { controls ->
                if (forward) controls.skipToNext() else controls.skipToPrevious()
            }
        }
    )

    private fun startFmService(forward: Boolean): Boolean {
        val action = if (forward) ACTION_FM_SEEK_NEXT else ACTION_FM_SEEK_PREVIOUS
        val intent = Intent(action).setClassName(PKG_RADIO_JANCAR, FQN_FM_SERVICE_JANCAR)
        return runCatching { appContext.startService(intent) != null }.getOrDefault(false)
    }

    private companion object {
        // FmService sólo reconoce estas actions vía startService; la sesión proxy no enruta
        // skip de forma fiable. Verificado contra com.jancar.radio.FmService.onStartCommand.
        const val PKG_RADIO_JANCAR = "com.jancar.radio"
        const val FQN_FM_SERVICE_JANCAR = "com.jancar.radio.FmService"
        const val ACTION_FM_SEEK_NEXT = "fmradio.seek.next"
        const val ACTION_FM_SEEK_PREVIOUS = "fmradio.seek.previous"
    }
}
