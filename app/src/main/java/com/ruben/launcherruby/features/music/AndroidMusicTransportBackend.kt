package com.ruben.launcherruby.features.music

import android.content.Context
import android.content.Intent
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient

internal class AndroidMusicTransportBackend(
    context: Context,
    private val mainHandler: Handler,
    private val activeController: () -> MediaController?,
    private val compatController: () -> MediaControllerCompat?,
    private val onRefreshRequested: () -> Unit,
    private val currentLifecycleGeneration: () -> Long,
    private val currentMediaSource: () -> Int,
    private val currentSessionToken: () -> Any?,
    private val currentProfileId: () -> String?
) : MusicTransportController.Backend {
    private val appContext = context.applicationContext

    override val shuffleMode: Int?
        get() = compatController()?.shuffleMode

    override val repeatMode: Int?
        get() = compatController()?.repeatMode

    override val supportsSeek: Boolean?
        get() = compatController()?.let { controller ->
            val actions = controller.playbackState?.actions ?: 0L
            actions and PlaybackStateCompat.ACTION_SEEK_TO != 0L
        }

    override fun togglePlayPause(beforeDispatch: () -> Unit): Boolean {
        val controller = activeController() ?: return false
        beforeDispatch()
        if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) {
            controller.transportControls.pause()
        } else {
            controller.transportControls.play()
        }
        return true
    }

    override fun skipToNext() { activeController()?.transportControls?.skipToNext() }

    override fun skipToPrevious() { activeController()?.transportControls?.skipToPrevious() }

    override fun setShuffleMode(mode: Int) {
        compatController()?.transportControls?.setShuffleMode(mode)
    }

    override fun setRepeatMode(mode: Int) {
        compatController()?.transportControls?.setRepeatMode(mode)
    }

    override fun seekTo(positionMs: Long) {
        compatController()?.transportControls?.seekTo(positionMs)
    }

    override fun seekNativeRadio(forward: Boolean) {
        // MusicTransportController only calls this route after establishing native-radio
        // validity. Capture the controller here so a later session replacement cannot receive
        // an obsolete fallback.
        nativeRadioSeekCoordinator.seek(forward, activeController())
    }

    override fun requestRefresh() = onRefreshRequested()

    private val currentRadioSeekSnapshot: () -> MusicNativeRadioSeekSnapshot = {
        MusicNativeRadioSeekSnapshot(
            lifecycleGeneration = currentLifecycleGeneration(),
            mediaSource = currentMediaSource(),
            sessionToken = currentSessionToken(),
            profileId = currentProfileId()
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
