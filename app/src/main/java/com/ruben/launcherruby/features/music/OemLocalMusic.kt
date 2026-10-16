package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient.MediaMetadataSnapshot
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog

/** Selects the local OEM player without replacing an independent Android media session. */
internal object OemLocalMusic {
    const val PACKAGE_NAME = "com.jancar.music"

    fun applies(source: Int, controllerPackage: String?): Boolean =
        source == MediaSourceCatalog.SOURCE_MUSIC &&
            (controllerPackage == null || JancarAppCatalog.isOemProxySourcePackage(controllerPackage))

    fun state(metadata: MediaMetadataSnapshot, contextRevision: Long): MusicManager.MusicState {
        val status = when (metadata.playState) {
            MediaSourceCatalog.PLAY_STATE_PLAYING -> PlaybackStatus.PLAYING
            MediaSourceCatalog.PLAY_STATE_PAUSED, MediaSourceCatalog.PLAY_STATE_STOPPED -> PlaybackStatus.PAUSED
            else -> PlaybackStatus.IDLE
        }
        val duration = metadata.durationMs.toLong().coerceAtLeast(0L)
        return MusicManager.MusicState(
            titulo = metadata.name,
            artista = metadata.info,
            reproduciendo = status == PlaybackStatus.PLAYING,
            paqueteApp = PACKAGE_NAME,
            appName = "Música USB/OEM",
            duracion = duration,
            posicion = metadata.positionMs.toLong().coerceIn(0L, duration),
            playbackSpeed = if (status == PlaybackStatus.PLAYING) 1f else 0f,
            positionUpdatedAtMs = metadata.positionUpdatedAtMs,
            playbackStatus = status,
            metadataOrigin = MetadataOrigin.OEM_LOCAL,
            playbackContextRevision = contextRevision
        )
    }
}
