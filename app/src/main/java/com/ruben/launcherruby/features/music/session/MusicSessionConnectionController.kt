package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    private val onSnapshotSeeded: (MediaController) -> Unit = {},
    private val registerNative: (MediaController, MediaController.Callback) -> Unit =
        { controller, callback -> controller.registerCallback(callback, mainHandler) },
    private val registerCompat: (MediaControllerCompat, MediaControllerCompat.Callback) -> Unit =
        { controller, callback -> controller.registerCallback(callback, mainHandler) },
    // Android 11+ (API 30+) freezes cached apps; MediaControllerCompat's extraBinder sends sync
    // IMediaSession IPC (unregister/register/getters) directly to the target app process and triggers
    // FREEZER BINDER TRANSACTION kills. Android 9 (AC8257, API 28) has no freezer and keeps compat.
    private val enableCompatSession: Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
) {
    private val context: Context = context.applicationContext
    private var mediaSessionManager: MediaSessionManager? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var callbackGeneration = 0L
    private val callbackLeaseGate = MusicSessionCallbackLeaseGate<MediaSession.Token>()
    private val reads = CoroutineScope(SupervisorJob() + DispatcherProvider.main)
    private var discoveryJob: Job? = null
    private var candidateRead: Job? = null
    private var candidateRetry: Job? = null
    private var snapshotRead: Job? = null
    private var receivedDuringRead = 0

    @Volatile var snapshot = MusicSessionSnapshot()
        private set

    @Volatile var activeController: MediaController? = null
        private set

    private val seekRevisionCounter = AtomicLong(0L)
    val seekRevision: Long get() = seekRevisionCounter.get()
    private val callbackSequenceCounter = AtomicLong(0L)

    @Volatile var compatController: MediaControllerCompat? = null
        private set

    var isStarted: Boolean = false
        private set

    private var callbackRetries = 0
    private var mediaCallback: MediaController.Callback? = null
    private var compatCallback: MediaControllerCompat.Callback? = null
    private var candidates: List<MediaController> = emptyList()
    private val candidateCallbacks = linkedMapOf<MediaSession.Token, CandidateCallback>()
    private val playback = mutableMapOf<MediaSession.Token, PlaybackState?>()
    private val warmedTokens = hashSetOf<MediaSession.Token>()
    private val selectionRefresh = Runnable {
        if (isStarted) activeController?.let { retrySelectedCallbacks(it) }
    }
    private val explicitSelectionRefresh = Runnable {
        if (isStarted) refreshCandidates()
    }

    fun playbackFor(controller: MediaController): PlaybackState? =
        if (activeController === controller) snapshot.playback else playback[controller.sessionToken]

    /** Preference changes also matter when Android's active session list is unchanged. */
    fun refreshSelection() {
        if (Looper.myLooper() == mainHandler.looper) {
            if (isStarted) refreshCandidates()
        } else {
            mainHandler.removeCallbacks(explicitSelectionRefresh)
            mainHandler.post(explicitSelectionRefresh)
        }
    }

    fun start() {
        if (isStarted) return
        val generation = ++callbackGeneration

        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        mediaSessionManager = manager

        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            mainHandler.post {
                if (isStarted && generation == callbackGeneration) {
                    discoveryJob?.cancel()
                    connect(controllers ?: emptyList())
                }
            }
        }
        sessionListener = listener

        try {
            manager.addOnActiveSessionsChangedListener(listener, notificationListenerComponent, mainHandler)
            isStarted = true
            discoveryJob = reads.launch {
                repeat(DISCOVERY_ATTEMPTS) { attempt ->
                    when (val result = readActiveSessions(manager)) {
                        is DiscoveryResult.Found -> {
                            if (isActive && generation == callbackGeneration && isStarted) connect(result.controllers)
                            return@launch
                        }
                        DiscoveryResult.Denied -> return@launch
                        DiscoveryResult.TransientFailure -> {
                            if (generation != callbackGeneration || !isStarted) return@launch
                            if (attempt + 1 < DISCOVERY_ATTEMPTS) delay(DISCOVERY_RETRY_DELAY_MS)
                        }
                    }
                }
            }
        } catch (e: SecurityException) {
            stop()
            throw e
        } catch (e: RuntimeException) {
            stop()
            throw e
        }
    }

    fun stop() {
        seekRevisionCounter.incrementAndGet()
        callbackSequenceCounter.incrementAndGet()
        ++callbackGeneration
        callbackLeaseGate.release()
        discoveryJob?.cancel()
        candidateRead?.cancel()
        candidateRetry?.cancel()
        snapshotRead?.cancel()
        discoveryJob = null
        candidateRead = null
        candidateRetry = null
        snapshotRead = null
        snapshot = MusicSessionSnapshot()
        playback.clear()
        warmedTokens.clear()
        mainHandler.removeCallbacks(selectionRefresh)
        mainHandler.removeCallbacks(explicitSelectionRefresh)
        callbackRetries = 0
        val retiredCandidates = candidateCallbacks.values.toList()
        candidateCallbacks.clear()
        candidates = emptyList()
        retiredCandidates.forEach { observed ->
            BestEffortCleanupRunner.run({ observed.controller.unregisterCallback(observed) })
        }
        val currentController = activeController
        val currentMediaCallback = mediaCallback
        val currentCompatController = compatController
        val currentCompatCallback = compatCallback
        val currentSessionListener = sessionListener
        val currentSessionManager = mediaSessionManager

        BestEffortCleanupRunner.run(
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
        candidateRead?.cancel()
        candidateRead = null
        // Reuse controllers already warmed on the worker, including the selected token.
        val previous = candidates.associateBy { it.sessionToken }
        candidates = controllers.distinctBy { it.sessionToken }.map { previous[it.sessionToken] ?: it }
        val tokens = candidates.mapTo(hashSetOf()) { it.sessionToken }
        playback.keys.retainAll(tokens)
        warmedTokens.retainAll(tokens)
        unregisterRetiredCandidateCallbacks(tokens)
        refreshCandidates()
    }

    private fun refreshCandidates() {
        if (candidateRead?.isActive == true) return
        candidateRetry?.cancel()
        candidateRetry = null
        val missing = candidates.filterNot { it.sessionToken in warmedTokens }
        if (missing.isEmpty()) {
            selectFromCandidates()
            return
        }
        if (activeController != null && candidates.none { it === activeController }) select(null)
        candidateRead = reads.launch {
            warmCandidates(missing)
            candidateRead = null
            selectFromCandidates()
            scheduleCandidateRetry()
        }
    }

    private suspend fun warmCandidates(controllers: List<MediaController>) = coroutineScope {
        val pending = ArrayDeque(controllers)
        repeat(minOf(READ_WORKERS, controllers.size)) {
            launch {
                while (true) {
                    val next = pending.removeFirstOrNull() ?: break
                    warmCandidate(next)
                }
            }
        }
    }

    private suspend fun warmCandidate(controller: MediaController) {
        val initial = read {
            controller.packageName // MediaController caches the package name after the first IPC.
            InitialPlayback(controller.playbackState)
        } ?: return
        val token = controller.sessionToken
        warmedTokens.add(token)
        if (!playback.containsKey(token)) playback[token] = initial.state
        if (activeController == null) selectFromCandidates(whileWarming = true)
    }

    private fun selectFromCandidates(whileWarming: Boolean = false) {
        if (!whileWarming && candidateRead?.isActive == true) return
        val usable = if (warmedTokens.size == candidates.size) candidates
        else candidates.filter { it.sessionToken in warmedTokens }
        select(selectController(usable))
    }

    private class InitialPlayback(val state: PlaybackState?)

    private fun retrySelectedCallbacks(controller: MediaController) {
        if (callbackRetries >= MAX_CALLBACK_RETRIES) return
        val nativeMissing = mediaCallback == null
        val compatMissing = enableCompatSession && compatCallback == null
        callbackRetries++
        registerSelectedCallbacks(controller)
        if ((nativeMissing && mediaCallback != null) || (compatMissing && compatCallback != null)) {
            seedSnapshot(controller)
        }
    }

    fun currentCallbackSequence(): Long = callbackSequenceCounter.get()

    /** Updates the cached snapshot on Main only if no newer callback superseded the live read, returning the active seekRevision or null if rejected. */
    fun applyLiveSeekSnapshot(
        controller: MediaController,
        expectedSeekRevision: Long,
        expectedCallbackSequence: Long,
        metadata: MediaMetadata?,
        playback: PlaybackState?
    ): Long? {
        if (activeController !== controller ||
            seekRevision != expectedSeekRevision ||
            callbackSequenceCounter.get() != expectedCallbackSequence
        ) return null
        val revision = if (!sameTrack(snapshot.metadata, metadata) || snapshot.playback.seekAction() != playback.seekAction()) {
            seekRevisionCounter.incrementAndGet()
        } else {
            seekRevision
        }
        callbackSequenceCounter.incrementAndGet()
        receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.METADATA or MusicSessionSnapshot.PLAYBACK
        snapshot.metadata = metadata
        snapshot.playback = playback
        this.playback[controller.sessionToken] = playback
        return revision
    }

    private fun select(next: MediaController?) {
        if (activeController?.sessionToken == next?.sessionToken) {
            synchronizeCandidateCallbacks()
            return
        }

        seekRevisionCounter.incrementAndGet()
        callbackSequenceCounter.incrementAndGet()
        callbackLeaseGate.release()
        snapshotRead?.cancel()
        mainHandler.removeCallbacks(selectionRefresh)
        callbackRetries = 0
        BestEffortCleanupRunner.run(
            { mediaCallback?.let { callback -> activeController?.unregisterCallback(callback) } },
            { compatCallback?.let { callback -> compatController?.unregisterCallback(callback) } }
        )
        mediaCallback = null
        compatCallback = null

        activeController = next
        snapshot = MusicSessionSnapshot(playback = next?.let { playback[it.sessionToken] })
        synchronizeCandidateCallbacks()
        compatController = null
        next?.let { controller ->
            callbackLeaseGate.claim(controller.sessionToken)
            registerSelectedCallbacks(controller)
            seedSnapshot(controller)
        }
        onControllerChanged(next)
        onQueueChanged(next)
    }

    private fun seedSnapshot(controller: MediaController) {
        val lease = callbackLeaseGate.leaseFor(controller.sessionToken) ?: return
        val compat = compatController
        val continuingRead = snapshotRead?.isActive == true
        snapshotRead?.cancel()
        if (!continuingRead) receivedDuringRead = 0
        snapshotRead = reads.launch {
            var seed = read { MusicSessionSnapshot.read(controller, compat) }
            var attempts = 0
            while (seed == null && attempts < MAX_RECOVERY_RETRIES) {
                attempts++
                delay(RECOVERY_RETRY_DELAY_MS)
                seed = read { MusicSessionSnapshot.read(controller, compat) }
            }
            if (seed == null) return@launch
            if (!callbackLeaseGate.isCurrent(lease, controller.sessionToken)) return@launch
            val previousPlayback = snapshot.playback
            val previousMetadata = snapshot.metadata
            snapshot.mergeSeed(seed, receivedDuringRead)
            if (!sameTrack(previousMetadata, snapshot.metadata) ||
                previousPlayback.seekAction() != snapshot.playback.seekAction()
            ) seekRevisionCounter.incrementAndGet()
            callbackSequenceCounter.incrementAndGet()
            playback[controller.sessionToken] = snapshot.playback
            if (previousPlayback?.state != snapshot.playback?.state) selectFromCandidates()
            if (activeController === controller) onSnapshotSeeded(controller)
        }
    }

    private fun sameTrack(previous: MediaMetadata?, next: MediaMetadata?): Boolean {
        if (previous === next) return true
        if (previous == null || next == null) return false
        val mediaId = previous.getText(MediaMetadata.METADATA_KEY_MEDIA_ID)?.toString()
        val nextId = next.getText(MediaMetadata.METADATA_KEY_MEDIA_ID)?.toString()
        if (!mediaId.isNullOrBlank() || !nextId.isNullOrBlank()) return mediaId == nextId
        return previous.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString() == next.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString() &&
            previous.getText(MediaMetadata.METADATA_KEY_ALBUM)?.toString() == next.getText(MediaMetadata.METADATA_KEY_ALBUM)?.toString() &&
            previous.artistForSeek() == next.artistForSeek()
    }

    private fun MediaMetadata.artistForSeek(): String? =
        (getText(MediaMetadata.METADATA_KEY_ARTIST) ?: getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.toString()

    private sealed interface DiscoveryResult {
        class Found(val controllers: List<MediaController>) : DiscoveryResult
        object Denied : DiscoveryResult
        object TransientFailure : DiscoveryResult
    }

    private suspend fun readActiveSessions(manager: MediaSessionManager): DiscoveryResult = try {
        val controllers = discoveryReads.run(READ_TIMEOUT_MS) {
            manager.getActiveSessions(notificationListenerComponent)
        }
        if (controllers != null) DiscoveryResult.Found(controllers) else DiscoveryResult.TransientFailure
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (security: SecurityException) {
        Log.w(TAG, "getActiveSessions denied", security)
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log("MUSIC_DISCOVERY_DENIED msg=${security.message}")
        }
        DiscoveryResult.Denied
    } catch (_: RuntimeException) {
        DiscoveryResult.TransientFailure
    }

    suspend fun <T> read(block: () -> T): T? = try {
        blockingReads.run(READ_TIMEOUT_MS, block = block)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        null
    }

    private fun registerSelectedCallbacks(controller: MediaController) {
        val lease = callbackLeaseGate.leaseFor(controller.sessionToken) ?: return
        if (mediaCallback == null) {
            val callback = mediaCallback(controller, lease)
            if (registerNativeCallback(controller, callback)) mediaCallback = callback
        }
        if (enableCompatSession) {
            val compat = compatController ?: runCatching {
                MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(controller.sessionToken))
            }.getOrNull()?.also { compatController = it }
            if (compat != null && compatCallback == null) {
                val callback = compatCallback(controller, lease)
                try {
                    registerCompat(compat, callback)
                    compatCallback = callback
                } catch (_: RuntimeException) {
                    BestEffortCleanupRunner.run({ compat.unregisterCallback(callback) })
                }
            }
        }
        val compatReady = !enableCompatSession || compatCallback != null
        if (mediaCallback != null && compatReady) {
            callbackRetries = 0
            mainHandler.removeCallbacks(selectionRefresh)
        } else if (callbackRetries < MAX_CALLBACK_RETRIES) {
            mainHandler.removeCallbacks(selectionRefresh)
            mainHandler.postDelayed(selectionRefresh, CALLBACK_REGISTRATION_RETRY_MS)
        }
    }

    private fun registerNativeCallback(controller: MediaController, callback: MediaController.Callback): Boolean {
        return try {
            registerNative(controller, callback)
            true
        } catch (_: RuntimeException) {
            // An OEM may throw after partially attaching the callback.
            BestEffortCleanupRunner.run({ controller.unregisterCallback(callback) })
            false
        }
    }

    private fun unregisterRetiredCandidateCallbacks(retainedTokens: Set<MediaSession.Token>) {
        val retired = candidateCallbacks.keys.filter { it !in retainedTokens }
        retired.forEach { token ->
            candidateCallbacks.remove(token)?.let { observed ->
                BestEffortCleanupRunner.run({ observed.controller.unregisterCallback(observed) })
            }
        }
    }

    private fun synchronizeCandidateCallbacks() {
        // The selected controller already has a native callback for metadata/playback.
        // Observe only other tokens to avoid duplicating its framework event delivery.
        val selectedToken = activeController?.sessionToken
        val tokens = candidates.mapTo(hashSetOf()) { it.sessionToken }.apply { remove(selectedToken) }
        unregisterRetiredCandidateCallbacks(tokens)
        candidates.forEach { controller ->
            if (controller.sessionToken != selectedToken && controller.sessionToken in warmedTokens &&
                controller.sessionToken !in candidateCallbacks) {
                val observed = CandidateCallback(controller)
                if (registerNativeCallback(controller, observed)) {
                    candidateCallbacks[controller.sessionToken] = observed
                }
            }
        }
        scheduleCandidateRetry()
    }

    private fun scheduleCandidateRetry() {
        if (candidateRetry?.isActive == true || candidateRead?.isActive == true) return
        if (candidates.none { it.sessionToken !in warmedTokens ||
                (it.sessionToken != activeController?.sessionToken && it.sessionToken !in candidateCallbacks) }) return
        candidateRetry = reads.launch {
            try {
                var retryDelay = CANDIDATE_RETRY_DELAY_MS
                for (attempt in 0 until MAX_RECOVERY_RETRIES) {
                    delay(retryDelay)
                    val warmedBefore = warmedTokens.size
                    warmCandidates(candidates.filterNot { it.sessionToken in warmedTokens })
                    if (warmedTokens.size != warmedBefore) selectFromCandidates()
                    else synchronizeCandidateCallbacks()
                    if (candidates.none { it.sessionToken !in warmedTokens ||
                            (it.sessionToken != activeController?.sessionToken && it.sessionToken !in candidateCallbacks) }) break
                    retryDelay = RECOVERY_RETRY_DELAY_MS
                }
            } finally {
                if (candidateRetry === kotlin.coroutines.coroutineContext[Job]) candidateRetry = null
            }
        }
    }

    /** Observe only playback transitions in other sessions, never their metadata/queue bursts. */
    private inner class CandidateCallback(val controller: MediaController) : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val token = controller.sessionToken
            if (candidateCallbacks[token] !== this) return
            if (playback.put(token, state)?.state != state?.state) {
                if (token in warmedTokens) selectFromCandidates() else refreshCandidates()
            }
        }

        override fun onSessionDestroyed() {
            if (candidateCallbacks[controller.sessionToken] !== this) return
            connect(candidates.filterNot { it.sessionToken == controller.sessionToken })
        }
    }

    private var diagnosticToken = -1L
    private var diagnosticEvents = 0

    private fun recordCallback(event: String, metadata: MediaMetadata? = null, queueSize: Int? = null) {
        val logger = CanBusDiagnosticLogger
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
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.METADATA
                if (!sameTrack(snapshot.metadata, metadata)) seekRevisionCounter.incrementAndGet()
                callbackSequenceCounter.incrementAndGet()
                snapshot.metadata = metadata
                recordCallback("metadata", metadata)
                onMetadataChanged(controller)
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (mediaCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                val previous = snapshot.playback
                receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.PLAYBACK
                if (previous.seekAction() != state.seekAction()) seekRevisionCounter.incrementAndGet()
                callbackSequenceCounter.incrementAndGet()
                snapshot.playback = state
                playback[controller.sessionToken] = state
                if (previous?.state != state?.state) selectFromCandidates()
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
                receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.QUEUE
                snapshot.queue = MusicSessionSnapshot.queueTracks(queue)
                recordCallback("queue", queueSize = queue?.size)
                onQueueChanged(controller)
            }
        }
    }

    private fun compatCallback(
        controller: MediaController,
        lease: MusicSessionCallbackLeaseGate.Lease<MediaSession.Token>
    ) = object : MediaControllerCompat.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            if (compatCallback !== this || !callbackLeaseGate.isCurrent(lease, controller.sessionToken)) return
            receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.COMPAT_PLAYBACK
            val actions = state?.actions
            if (snapshot.compatActions == actions) return
            snapshot.compatActions = actions
            onPlaybackChanged(controller)
        }

        override fun onShuffleModeChanged(shuffleMode: Int) {
            if (compatCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.SHUFFLE
                snapshot.shuffle = shuffleMode
                onShuffleChanged()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (compatCallback === this && callbackLeaseGate.isCurrent(lease, controller.sessionToken)) {
                receivedDuringRead = receivedDuringRead or MusicSessionSnapshot.REPEAT
                snapshot.repeat = repeatMode
                onRepeatChanged()
            }
        }
    }

    companion object {
        private const val TAG = "MusicSessionConnCtrl"
        private const val READ_WORKERS = 2
        private val blockingReads = IsolatedBlockingCallExecutor("MediaSessionRead", threads = READ_WORKERS)
        private val discoveryReads = IsolatedBlockingCallExecutor("MediaSessionDiscovery", threads = 1)
        private const val READ_TIMEOUT_MS = 1_000L
        private const val DISCOVERY_ATTEMPTS = 4
        private const val DISCOVERY_RETRY_DELAY_MS = 250L
        private const val CANDIDATE_RETRY_DELAY_MS = 1_000L
        private const val RECOVERY_RETRY_DELAY_MS = 5_000L
        private const val MAX_RECOVERY_RETRIES = 6
        private const val MAX_CALLBACK_RETRIES = 3
        private const val CALLBACK_REGISTRATION_RETRY_MS = 1_000L
    }
}
