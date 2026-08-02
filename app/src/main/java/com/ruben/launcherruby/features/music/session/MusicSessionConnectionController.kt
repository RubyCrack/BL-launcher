package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat

/**
 * Owns the Android MediaSession plumbing: listener registration, active native controller,
 * compat controller, callbacks and teardown. Product decisions stay in MusicManager.
 */
internal class MusicSessionConnectionController(
    context: Context,
    private val notificationListenerComponent: ComponentName,
    private val mainHandler: Handler,
    private val selectController: (List<MediaController>) -> MediaController?,
    private val onControllerChanged: (MediaController?) -> Unit,
    private val onMetadataChanged: (MediaController?) -> Unit,
    private val onPlaybackChanged: (MediaController?) -> Unit,
    private val onQueueChanged: (MediaController?) -> Unit,
    private val onShuffleChanged: () -> Unit,
    private val onRepeatChanged: () -> Unit
) {
    private val context: Context = context.applicationContext
    private var mediaSessionManager: MediaSessionManager? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val callbackGate = MusicSessionCallbackGate()

    var activeController: MediaController? = null
        private set

    var compatController: MediaControllerCompat? = null
        private set

    var isStarted: Boolean = false
        private set

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            onMetadataChanged(activeController)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            onPlaybackChanged(activeController)
        }

        override fun onQueueChanged(queue: MutableList<android.media.session.MediaSession.QueueItem>?) {
            onQueueChanged(activeController)
        }
    }

    private val compatCallback = object : MediaControllerCompat.Callback() {
        override fun onShuffleModeChanged(shuffleMode: Int) {
            onShuffleChanged()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            onRepeatChanged()
        }
    }

    fun start() {
        if (isStarted) return
        val generation = callbackGate.start()

        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        mediaSessionManager = manager

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            mainHandler.post {
                if (isStarted && callbackGate.isCurrent(generation)) {
                    connect(controllers ?: emptyList())
                }
            }
        }
        sessionListener = listener

        try {
            manager.addOnActiveSessionsChangedListener(listener, notificationListenerComponent)
            connect(manager.getActiveSessions(notificationListenerComponent) ?: emptyList())
            isStarted = true
        } catch (e: SecurityException) {
            stop()
            throw e
        }
    }

    fun stop() {
        callbackGate.stop()
        activeController?.unregisterCallback(mediaCallback)
        activeController = null

        compatController?.unregisterCallback(compatCallback)
        compatController = null

        sessionListener?.let { listener ->
            mediaSessionManager?.removeOnActiveSessionsChangedListener(listener)
        }
        sessionListener = null
        mediaSessionManager = null
        isStarted = false
    }

    private fun connect(controllers: List<MediaController>) {
        val next = selectController(controllers)
        if (!SessionTokenChangePolicy.didChange(activeController?.sessionToken, next?.sessionToken)) {
            return
        }

        activeController?.unregisterCallback(mediaCallback)
        compatController?.unregisterCallback(compatCallback)

        activeController = next
        compatController = next?.sessionToken?.let { token ->
            runCatching {
                MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(token))
            }.getOrNull()
        }

        activeController?.registerCallback(mediaCallback, mainHandler)
        compatController?.registerCallback(compatCallback, mainHandler)
        onControllerChanged(next)
        onQueueChanged(next)
    }
}
