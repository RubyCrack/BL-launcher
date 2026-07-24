package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Centralizes the final publication contract for MusicState and artwork.
 *
 * MusicManager still resolves Android/OEM data; this class owns the synchronized write,
 * generation guard, optimism overlay and metadata transition hook.
 */
internal class MusicStatePublicationController(
    private val publicationLock: Any,
    private val currentGeneration: () -> Long,
    private val stateSink: MutableStateFlow<MusicManager.MusicState>,
    private val artworkSink: MutableStateFlow<android.graphics.Bitmap?>,
    private val publicationSink: MutableStateFlow<MusicArtworkPublication>,
    private val applyOptimism: (MusicManager.MusicState) -> MusicManager.MusicState,
    private val logMetadataTransition: (String, MetadataOrigin, PlaybackStatus) -> Unit
) {
    private var publicationRevision = 0L

    fun publishController(
        generation: Long,
        packageName: String,
        result: MusicStateBuilder.Result
    ) {
        synchronized(publicationLock) {
            if (generation != currentGeneration()) return

            // Consumers react to artwork and read state.value, so state must be updated first.
            val publishedState = applyOptimism(result.state)
            stateSink.value = publishedState
            artworkSink.value = result.caratula
            publishArtwork(packageName, publishedState, result.caratula)
            logMetadataTransition(packageName, publishedState.metadataOrigin, publishedState.playbackStatus)
        }
    }

    fun publishNoControllerBluetooth(
        generation: Long,
        state: MusicManager.MusicState,
        packageName: String
    ) {
        synchronized(publicationLock) {
            if (generation != currentGeneration()) return

            val publishedState = applyOptimism(state)
            stateSink.value = publishedState
            artworkSink.value = null
            publishArtwork(packageName, publishedState, null)
            logMetadataTransition(packageName, publishedState.metadataOrigin, publishedState.playbackStatus)
        }
    }

    fun publishNoControllerFallback(
        generation: Long,
        state: MusicManager.MusicState
    ) {
        synchronized(publicationLock) {
            if (generation != currentGeneration()) return
            stateSink.value = state
            publishArtwork(state.paqueteApp, state, null)
        }
    }

    fun clear() {
        synchronized(publicationLock) {
            val state = MusicManager.MusicState()
            stateSink.value = state
            artworkSink.value = null
            publishArtwork("", state, null)
        }
    }

    private fun publishArtwork(
        packageName: String,
        state: MusicManager.MusicState,
        artwork: android.graphics.Bitmap?
    ) {
        publicationRevision++
        publicationSink.value = MusicArtworkPublication(
            source = MusicArtworkSource(
                packageName = state.paqueteApp.ifBlank { packageName },
                title = state.titulo,
                artist = state.artista,
                album = state.album,
                revision = publicationRevision
            ),
            state = state,
            artwork = artwork
        )
    }
}
