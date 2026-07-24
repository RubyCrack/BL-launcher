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

internal class HomeAcceptedArtworkTitleState {
    private var acceptedTitle: String? = null

    fun onArtwork(title: String, acceptedRealArtwork: Boolean): Boolean {
        if (!acceptedRealArtwork) return false
        val changed = title != acceptedTitle
        acceptedTitle = title
        return changed
    }
}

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
        val isReplay: Boolean
    )

    var activeKey: AlbumArtSnapshotKey? = null
        private set

    private var realArtworkVersion = 0L
    private var publicationToken: PublicationToken? = null
    private var playbackStatus: PlaybackStatus? = null
    private var hasRealArtwork: Boolean? = null

    fun activate(key: AlbumArtSnapshotKey): Request {
        activeKey = key
        return Request(key, realArtworkVersion)
    }

    fun onPublication(
        source: MusicArtworkSource,
        key: AlbumArtSnapshotKey,
        nextPlaybackStatus: PlaybackStatus,
        hasRealArtwork: Boolean = false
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
            isReplay = previousToken == nextToken &&
                playbackStatus == nextPlaybackStatus &&
                this.hasRealArtwork == hasRealArtwork
        )
        activeKey = key
        publicationToken = nextToken
        playbackStatus = nextPlaybackStatus
        this.hasRealArtwork = hasRealArtwork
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
        packageName == other.packageName &&
            title == other.title &&
            artist == other.artist &&
            album == other.album
}
