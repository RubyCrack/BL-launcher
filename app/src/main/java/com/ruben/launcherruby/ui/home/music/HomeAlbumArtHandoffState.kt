package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotPolicy
import com.ruben.launcherruby.features.music.policy.PlaybackStatus

internal enum class HomeAlbumArtOwnership {
    NONE,
    MUSIC,
    RADIO
}

internal object HomeAlbumArtTransitionPolicy {
    fun shouldClearVisible(
        previousKey: AlbumArtSnapshotKey?,
        nextKey: AlbumArtSnapshotKey,
        visibleOwnership: HomeAlbumArtOwnership,
        nextUsesRadioIcon: Boolean
    ): Boolean {
        if (visibleOwnership == HomeAlbumArtOwnership.NONE) return false
        if (previousKey != nextKey) return true
        val nextOwnership = if (nextUsesRadioIcon) {
            HomeAlbumArtOwnership.RADIO
        } else {
            HomeAlbumArtOwnership.MUSIC
        }
        return visibleOwnership != nextOwnership
    }
}

internal data class HomeAlbumArtTrackIdentity(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val mediaId: String = "",
    val contextRevision: Long = 0L
)

internal class HomeAcceptedArtworkTrackState {
    private var acceptedTrack: HomeAlbumArtTrackIdentity? = null

    fun belongsTo(source: MusicArtworkSource): Boolean = acceptedTrack == source.trackIdentity()

    fun onArtwork(source: MusicArtworkSource, acceptedRealArtwork: Boolean): Boolean {
        if (!acceptedRealArtwork) return false
        val nextTrack = source.trackIdentity()
        val changed = nextTrack != acceptedTrack
        acceptedTrack = nextTrack
        return changed
    }
}

internal class HomeAlbumArtDeadlineState {
    private var deadlineMs: Long? = null

    fun nextDelay(
        hasVisibleArtwork: Boolean,
        playbackStatus: PlaybackStatus,
        nowMs: Long,
        restart: Boolean
    ): Long? {
        val nominalDelay = AlbumArtSnapshotPolicy.missingArtworkDelay(
            hasVisibleArtwork = hasVisibleArtwork,
            playbackStatus = playbackStatus
        )
        if (nominalDelay == null) {
            if (restart) deadlineMs = null
            return null
        }

        val candidateDeadline = nowMs + nominalDelay
        val currentDeadline = deadlineMs
        val nextDeadline = when {
            restart || currentDeadline == null -> candidateDeadline
            nominalDelay == AlbumArtSnapshotPolicy.INITIAL_PLACEHOLDER_GRACE_MS ->
                minOf(currentDeadline, candidateDeadline)
            else -> currentDeadline
        }
        deadlineMs = nextDeadline
        return (nextDeadline - nowMs).coerceAtLeast(0L)
    }

    fun clear() {
        deadlineMs = null
    }
}

internal class HomeAlbumArtFallbackLifecycleState(
    initiallyResumed: Boolean = false,
    private val deadline: HomeAlbumArtDeadlineState = HomeAlbumArtDeadlineState()
) {
    private var resumed = initiallyResumed

    val canDeliver: Boolean
        get() = resumed

    fun shouldRearmOnResume(
        hasRealArtwork: Boolean,
        playbackStatus: PlaybackStatus
    ): Boolean = !hasRealArtwork ||
        playbackStatus == PlaybackStatus.IDLE ||
        playbackStatus == PlaybackStatus.DISCONNECTED

    fun nextDelay(
        hasVisibleArtwork: Boolean,
        playbackStatus: PlaybackStatus,
        nowMs: Long,
        restart: Boolean
    ): Long? {
        if (!resumed) {
            if (restart) {
                deadline.nextDelay(hasVisibleArtwork, playbackStatus, nowMs, restart = true)
            }
            return null
        }
        return deadline.nextDelay(hasVisibleArtwork, playbackStatus, nowMs, restart)
    }

    fun pause() {
        resumed = false
    }

    fun resume() {
        resumed = true
    }

    fun clear() {
        deadline.clear()
    }
}

internal data class HomeAlbumArtSnapshotWrite(
    val key: AlbumArtSnapshotKey,
    val bitmapIdentity: Int,
    val bitmapGeneration: Int
)

internal class HomeAlbumArtSnapshotWriteState {
    internal class Reservation internal constructor(
        val write: HomeAlbumArtSnapshotWrite,
        internal val generation: Long
    )

    private var inFlight: Reservation? = null
    private var completed: HomeAlbumArtSnapshotWrite? = null
    private var nextReservationGeneration = 0L

    @Synchronized
    fun begin(write: HomeAlbumArtSnapshotWrite): Reservation? {
        if (write == inFlight?.write || write == completed) return null
        return Reservation(write, ++nextReservationGeneration).also { inFlight = it }
    }

    @Synchronized
    fun complete(reservation: Reservation, success: Boolean) {
        if (inFlight !== reservation) return
        inFlight = null
        if (success) completed = reservation.write
    }

    @Synchronized
    fun onTrimMemory() {
        inFlight = null
    }
}

internal data class HomeAlbumArtRenderSignature(
    val usesRadioIcon: Boolean = false,
    val esCaratulaParaPalette: Boolean = false
)

internal class HomeAlbumArtHandoffState {
    data class Request(
        val key: AlbumArtSnapshotKey,
        val realArtworkVersionAtRequest: Long
    )

    data class PublicationToken(
        val source: MusicArtworkSource,
        val key: AlbumArtSnapshotKey
    )

    data class PublicationTransition(
        val token: PublicationToken,
        val keyChanged: Boolean,
        val trackChanged: Boolean,
        val playbackStatusChanged: Boolean,
        val artworkPresenceChanged: Boolean,
        val renderSignatureChanged: Boolean,
        val isReplay: Boolean,
        val presentationDiscarded: Boolean
    )

    var activeKey: AlbumArtSnapshotKey? = null
        private set

    private var realArtworkVersion = 0L
    private var publicationToken: PublicationToken? = null
    private var presentationDiscarded = false

    fun discardPresentation() {
        presentationDiscarded = true
        invalidateSnapshotRequests()
    }
    private var playbackStatus: PlaybackStatus? = null
    private var hasRealArtwork: Boolean? = null
    private var renderSignature: HomeAlbumArtRenderSignature? = null

    fun activate(key: AlbumArtSnapshotKey): Request {
        activeKey = key
        return Request(key, realArtworkVersion)
    }

    fun onPublication(
        source: MusicArtworkSource,
        key: AlbumArtSnapshotKey,
        nextPlaybackStatus: PlaybackStatus,
        hasRealArtwork: Boolean = false,
        renderSignature: HomeAlbumArtRenderSignature = HomeAlbumArtRenderSignature()
    ): PublicationTransition? {
        val previousToken = publicationToken
        if (previousToken != null) {
            if (source.revision < previousToken.source.revision) return null
            if (source.revision == previousToken.source.revision && source != previousToken.source) {
                return null
            }
        }

        val nextToken = PublicationToken(source, key)
        val transition = PublicationTransition(
            token = nextToken,
            keyChanged = activeKey != key,
            trackChanged = previousToken == null ||
                !previousToken.source.isSameTrack(source),
            playbackStatusChanged = playbackStatus != nextPlaybackStatus,
            artworkPresenceChanged = this.hasRealArtwork != hasRealArtwork,
            renderSignatureChanged = this.renderSignature != renderSignature,
            presentationDiscarded = presentationDiscarded,
            isReplay = !presentationDiscarded && previousToken == nextToken &&
                playbackStatus == nextPlaybackStatus &&
                this.hasRealArtwork == hasRealArtwork &&
                this.renderSignature == renderSignature
        )
        presentationDiscarded = false
        activeKey = key
        publicationToken = nextToken
        playbackStatus = nextPlaybackStatus
        this.hasRealArtwork = hasRealArtwork
        this.renderSignature = renderSignature
        return transition
    }

    fun isCurrent(token: PublicationToken): Boolean = token == publicationToken

    fun onRealArtwork() {
        invalidateSnapshotRequests()
    }

    fun invalidateSnapshotRequests() {
        realArtworkVersion++
    }

    fun accepts(request: Request): Boolean =
        AlbumArtSnapshotPolicy.accepts(
            requested = request.key,
            active = activeKey,
            realArtworkVersionAtRequest = request.realArtworkVersionAtRequest,
            currentRealArtworkVersion = realArtworkVersion
        )

    private fun MusicArtworkSource.isSameTrack(other: MusicArtworkSource): Boolean =
        trackIdentity() == other.trackIdentity()
}

internal fun MusicArtworkSource.trackIdentity() = HomeAlbumArtTrackIdentity(
    packageName = packageName,
    title = if (mediaId.isBlank()) title else "",
    artist = if (mediaId.isBlank()) artist else "",
    album = if (mediaId.isBlank()) album else "",
    mediaId = mediaId,
    contextRevision = contextRevision
)
