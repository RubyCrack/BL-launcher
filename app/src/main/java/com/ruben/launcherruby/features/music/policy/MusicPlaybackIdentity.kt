package com.ruben.launcherruby.features.music.policy

import com.ruben.launcherruby.features.music.MusicManager.MusicState

internal data class MusicPlaybackIdentity(
    val contextRevision: Long,
    val packageName: String,
    val mediaId: String,
    val title: String,
    val artist: String,
    val album: String,
    val isRadio: Boolean
)

internal fun MusicState.playbackIdentity(): MusicPlaybackIdentity {
    val trackId = mediaId.takeIf { metadataOrigin == MetadataOrigin.MEDIA_SESSION }.orEmpty()
    val hasMediaId = trackId.isNotBlank()
    // Metadata-only corrections must not cancel a seek when the provider identifies the track.
    return MusicPlaybackIdentity(playbackContextRevision, paqueteApp, trackId,
        if (hasMediaId) "" else titulo, if (hasMediaId) "" else artista,
        if (hasMediaId) "" else album, esRadio)
}
