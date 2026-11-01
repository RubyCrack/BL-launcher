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
    private val onRepeatChanged: () -> Unit,
    private val registerNative: (MediaController, MediaController.Callback) -> Unit =
        { controller, callback -> controller.registerCallback(callback, mainHandler) },
    private val registerCompat: (MediaControllerCompat, MediaControllerCompat.Callback) -> Unit =
        { controller, callback -> controller.registerCallback(callback, mainHandler) }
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

    private var callbackRetries = 0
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
        callbackRetries = 0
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
            activeController?.let { controller ->
                val nativeMissing = mediaCallback == null
                val compatMissing = compatCallback == null
                registerSelectedCallbacks(controller)
                // Resample state that may have changed while its callback was missing.
                if (nativeMissing && mediaCallback != null) {
                    onMetadataChanged(controller)
                    onQueueChanged(controller)
                }
                if (compatMissing && compatCallback != null) onShuffleChanged()
            }
            synchronizeCandidateCallbacks()
            return
        }

        callbackLeaseGate.release()
        mainHandler.removeCallbacks(selectionRefresh)
        callbackRetries = 0
        BestEffortCleanup.runAll(
            { mediaCallback?.let { callback -> activeController?.unregisterCallback(callback) } },
            { compatCallback?.let { callback -> compatController?.unregisterCallback(callback) } }
        )
        mediaCallback = null
        compatCallback = null

        activeController = next
        synchronizeCandidateCallbacks()
        compatController = null
        next?.let { controller ->
            callbackLeaseGate.claim(controller.sessionToken)
            registerSelectedCallbacks(controller)
        }
        onControllerChanged(next)
        onQueueChanged(next)
    }

    private fun registerSelectedCallbacks(controller: MediaController) {
        val lease = callbackLeaseGate.leaseFor(controller.sessionToken) ?: return
        if (mediaCallback == null) {
            val callback = mediaCallback(controller, lease)
            if (registerNativeCallback(controller, callback)) mediaCallback = callback
        }
        if (compatController == null) {
            compatController = runCatching {
                MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(controller.sessionToken))
            }.getOrNull()
        }
        val compat = compatController
        if (compat != null && compatCallback == null) {
            val callback = compatCallback(controller, lease)
            try {
                registerCompat(compat, callback)
                compatCallback = callback
            } catch (_: RuntimeException) {
                BestEffortCleanup.runAll({ compat.unregisterCallback(callback) })
            }
        }
        mainHandler.removeCallbacks(selectionRefresh)
        if (mediaCallback != null && compatCallback != null) {
            callbackRetries = 0
        } else if (callbackRetries < MAX_CALLBACK_RETRIES) {
            callbackRetries++
            mainHandler.postDelayed(selectionRefresh, CALLBACK_REGISTRATION_RETRY_MS)
        }
    }

    private fun registerNativeCallback(controller: MediaController, callback: MediaController.Callback): Boolean {
        return try {
            registerNative(controller, callback)
            true
        } catch (_: RuntimeException) {
            // An OEM may throw after partially attaching the callback.
            BestEffortCleanup.runAll({ controller.unregisterCallback(callback) })
            false
        }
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
                if (registerNativeCallback(controller, observed)) {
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

    private var diagnosticToken = -1L
    private var diagnosticEvents = 0

    private fun recordCallback(event: String, metadata: MediaMetadata? = null, queueSize: Int? = null) {
        val logger = com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
        if (!logger.isAcceptingEvents) return
        if (diagnosticToken != logger.activeSessionToken) {
            diagnosticToken = logger.activeSessionToken
            diagnosticEvents = 0
        }
        if (diagnosticEvents >= 120) return
        diagnosticEvents++
        logger.log("MUSIC_CALLBACK event=$event seq=$diagnosticEvents elapsedMs=${android.os.SystemClock.elapsedRealtime()} " +
            "titlePresent=${!metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()} " +
            "artistPresent=${!metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).isNullOrBlank()} " +
            "mediaIdPresent=${!metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).isNullOrBlank()} queueSize=$queueSize")
    }

    private fun mediaCallback(
        controller: MediaController,
        lease: MusicSessionCallbackLeaseGate.Lease<MediaSession.Token>
    ) = object : MediaController.Callback() {
        private var lastState = controller.playbackState?.state

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                recordCallback("metadata", metadata)
                onMetadataChanged(controller)
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                if (lastState != state?.state) {
                    lastState = state?.state
                    connect(candidates)
                }
                if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                    recordCallback("playback")
                    onPlaybackChanged(controller)
                }
            }
        }

        override fun onSessionDestroyed() {
            if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                connect(candidates.filterNot { it.sessionToken == controller.sessionToken })
            }
        }

        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
            if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                recordCallback("queue", queueSize = queue?.size)
                onQueueChanged(controller)
            }
        }
    }

    private fun compatCallback(
        controller: MediaController,
        lease: MusicSessionCallbackLeaseGate.Lease<MediaSession.Token>
    ) = object : MediaControllerCompat.Callback() {
        override fun onShuffleModeChanged(shuffleMode: Int) {
            if (compatCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onShuffleChanged()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (compatCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                onRepeatChanged()
            }
        }
    }

    companion object {
        private const val MAX_CALLBACK_RETRIES = 3
        private const val CALLBACK_REGISTRATION_RETRY_MS = 1_000L
    }
}
