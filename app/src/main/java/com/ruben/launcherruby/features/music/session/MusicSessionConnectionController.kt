package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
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
    private var candidates: List<MediaController> = emptyList()
    private val candidateCallbacks = linkedMapOf<MediaSession.Token, CandidateCallback>()
    private val selectionRefresh = Runnable {
        if (isStarted) connect(candidates)
    }

    /** Preference changes also matter when Android's active session list is unchanged. */
    fun refreshSelection() {
        if (Looper.myLooper() == mainHandler.looper) {
            if (isStarted) connect(candidates)
        } else {
            mainHandler.removeCallbacks(selectionRefresh)
            mainHandler.post(selectionRefresh)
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
            manager.addOnActiveSessionsChangedListener(listener, notificationListenerComponent, mainHandler)
            connect(manager.getActiveSessions(notificationListenerComponent).orEmpty())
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
        mainHandler.removeCallbacks(selectionRefresh)
        val retiredCandidates = candidateCallbacks.values.toList()
        candidateCallbacks.clear()
        candidates = emptyList()
        retiredCandidates.forEach { observed ->
            BestEffortCleanup.runAll({ observed.controller.unregisterCallback(observed) })
        }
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
        candidates = controllers.toList()
        val next = selectController(controllers)
        if (!SessionTokenChangePolicy.didChange(activeController?.sessionToken, next?.sessionToken)) {
            synchronizeCandidateCallbacks()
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
        synchronizeCandidateCallbacks()
        compatController = next?.sessionToken?.let { token ->
            runCatching {
                MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(token))
            }.getOrNull()
        }

        next?.let { controller ->
            val lease = callbackLeaseGate.claim(controller.sessionToken)
            mediaCallback = mediaCallback(controller, lease).also { callback ->
                runCatching { controller.registerCallback(callback, mainHandler) }
            }
            compatCallback = compatCallback(controller, lease).also { callback ->
                runCatching { compatController?.registerCallback(callback, mainHandler) }
            }
        }
        onControllerChanged(next)
        onQueueChanged(next)
    }

    private fun synchronizeCandidateCallbacks() {
        // The selected controller already has a native callback for metadata/playback.
        // Observe only other tokens to avoid duplicating its framework event delivery.
        val selectedToken = activeController?.sessionToken
        val tokens = candidates.mapTo(hashSetOf()) { it.sessionToken }.apply { remove(selectedToken) }
        val retired = candidateCallbacks.keys.filter { it !in tokens }
        retired.forEach { token ->
            candidateCallbacks.remove(token)?.let { observed ->
                BestEffortCleanup.runAll({ observed.controller.unregisterCallback(observed) })
            }
        }
        candidates.forEach { controller ->
            if (controller.sessionToken != selectedToken && controller.sessionToken !in candidateCallbacks) {
                val observed = CandidateCallback(controller)
                val registered = runCatching {
                    controller.registerCallback(observed, mainHandler)
                    true
                }.getOrDefault(false)
                if (registered) {
                    candidateCallbacks[controller.sessionToken] = observed
                }
            }
        }
    }

    /** Observe only playback transitions in other sessions, never their metadata/queue bursts. */
    private inner class CandidateCallback(val controller: MediaController) : MediaController.Callback() {
        private var lastState = controller.playbackState?.state

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (candidateCallbacks[controller.sessionToken] !== this) return
            val nextState = state?.state
            if (lastState == nextState) return
            lastState = nextState
            connect(candidates)
        }

        override fun onSessionDestroyed() {
            if (candidateCallbacks[controller.sessionToken] !== this) return
            connect(candidates.filterNot { it.sessionToken == controller.sessionToken })
        }
    }

    private fun mediaCallback(
        controller: MediaController,
        lease: MusicSessionCallbackLeaseGate.Lease<MediaSession.Token>
    ) = object : MediaController.Callback() {
        private var lastState = controller.playbackState?.state

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onMetadataChanged(controller)
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                if (lastState != state?.state) {
                    lastState = state?.state
                    connect(candidates)
                }
                if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                    onPlaybackChanged(controller)
                }
            }
        }

        override fun onSessionDestroyed() {
            if (callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                connect(candidates.filterNot { it.sessionToken == controller.sessionToken })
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
