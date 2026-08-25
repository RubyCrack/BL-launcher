package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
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
    private val callbackLeaseGate = MusicSessionCallbackLeaseGate<MediaSession.Token>()

    var activeController: MediaController? = null
        private set

    var compatController: MediaControllerCompat? = null
        private set

    var isStarted: Boolean = false
        private set

    private var mediaCallback: MediaController.Callback? = null
    private var compatCallback: MediaControllerCompat.Callback? = null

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
            connect(manager.getActiveSessions(notificationListenerComponent))
            isStarted = true
        } catch (e: SecurityException) {
            stop()
            throw e
        } catch (e: RuntimeException) {
            stop()
            throw e
        }
    }

    fun stop() {
        callbackGate.stop()
        callbackLeaseGate.release()
        val currentController = activeController
        val currentMediaCallback = mediaCallback
        val currentCompatController = compatController
        val currentCompatCallback = compatCallback
        val currentSessionListener = sessionListener
        val currentSessionManager = mediaSessionManager

        BestEffortCleanup.runAll(
            { currentMediaCallback?.let { currentController?.unregisterCallback(it) } },
            { currentCompatCallback?.let { currentCompatController?.unregisterCallback(it) } },
            { currentSessionListener?.let { currentSessionManager?.removeOnActiveSessionsChangedListener(it) } }
        )

        mediaCallback = null
        activeController = null
        compatCallback = null
        compatController = null
        sessionListener = null
        mediaSessionManager = null
        isStarted = false
    }

    private fun connect(controllers: List<MediaController>) {
        val next = selectController(controllers)
        if (!SessionTokenChangePolicy.didChange(activeController?.sessionToken, next?.sessionToken)) {
            return
        }

        callbackLeaseGate.release()
        BestEffortCleanup.runAll(
            { mediaCallback?.let { callback -> activeController?.unregisterCallback(callback) } },
            { compatCallback?.let { callback -> compatController?.unregisterCallback(callback) } }
        )
        mediaCallback = null
        compatCallback = null

        activeController = next
        compatController = next?.sessionToken?.let { token ->
            runCatching {
                MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(token))
            }.getOrNull()
        }

        next?.let { controller ->
            val lease = callbackLeaseGate.claim(controller.sessionToken)
            mediaCallback = mediaCallback(controller, lease).also { callback ->
                controller.registerCallback(callback, mainHandler)
            }
            compatCallback = compatCallback(controller, lease).also { callback ->
                compatController?.registerCallback(callback, mainHandler)
            }
        }
        onControllerChanged(next)
        onQueueChanged(next)
    }

    private fun mediaCallback(
        controller: MediaController,
        lease: MusicSessionCallbackLeaseGate.Lease<MediaSession.Token>
    ) = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onMetadataChanged(controller)
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onPlaybackChanged(controller)
            }
        }

        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onQueueChanged(controller)
            }
        }
    }

    private fun compatCallback(
        controller: MediaController,
        lease: MusicSessionCallbackLeaseGate.Lease<MediaSession.Token>
    ) = object : MediaControllerCompat.Callback() {
        override fun onShuffleModeChanged(shuffleMode: Int) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onShuffleChanged()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onRepeatChanged()
            }
        }
    }
}
