package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.exposesMediaId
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
    private val publicationSink: MutableStateFlow<MusicArtworkPublication>,
    private val applyOptimism: (MusicManager.MusicState) -> MusicManager.MusicState,
    private val logMetadataTransition: (String, MusicManager.MusicState, Long) -> Unit,
    private val currentProfile: () -> String = { "" },
    private val isCurrentContext: (MusicManager.MusicState) -> Boolean = { true }
) {
    private val artworkRevisionState = MusicArtworkRevisionState()

    fun publish(
        generation: Long,
        state: MusicManager.MusicState,
        packageName: String,
        artwork: android.graphics.Bitmap? = null
    ) {
        synchronized(publicationLock) {
            if (generation != currentGeneration() || !isCurrentContext(state)) return

            val profileId = currentProfile()
            val publishedState = applyOptimism(state)
            // Artwork consumers must observe the corresponding state first.
            stateSink.value = publishedState
            if (profileId != currentProfile() || !isCurrentContext(state)) return
            val revision = publishArtwork(packageName, publishedState, artwork, profileId)
            logMetadataTransition(packageName, publishedState, revision)
        }
    }

    fun publishNoControllerFallback(
        generation: Long,
        state: MusicManager.MusicState
    ) {
        synchronized(publicationLock) {
            if (generation != currentGeneration() || !isCurrentContext(state)) return
            val profileId = currentProfile()
            stateSink.value = state
            if (profileId != currentProfile() || !isCurrentContext(state)) return
            publishArtwork(state.paqueteApp, state, null, profileId)
        }
    }

    fun clear() {
        synchronized(publicationLock) {
            val state = MusicManager.MusicState(playbackContextRevision = stateSink.value.playbackContextRevision)
            stateSink.value = state
            publishArtwork("", state, null, currentProfile())
        }
    }

    private fun publishArtwork(
        packageName: String,
        state: MusicManager.MusicState,
        artwork: android.graphics.Bitmap?,
        profileId: String
    ): Long {
        val resolvedPackageName = state.paqueteApp.ifBlank { packageName }
        val mediaId = state.mediaId.takeIf { state.metadataOrigin.exposesMediaId() }.orEmpty()
        val revision = artworkRevisionState.revisionFor(
            MusicArtworkSemanticIdentity(
                packageName = resolvedPackageName,
                title = state.titulo,
                artist = state.artista,
                album = state.album,
                profileId = profileId, mediaId = mediaId, contextRevision = state.playbackContextRevision,
                artwork = artwork?.let {
                    MusicArtworkBitmapIdentity(
                        instanceId = System.identityHashCode(it),
                        generationId = it.generationId
                    )
                }
            )
        )
        val previous = publicationSink.value
        if (previous.source.revision != revision || previous.artwork !== artwork ||
            previous.state.playbackStatus != state.playbackStatus ||
            previous.state.reproduciendo != state.reproduciendo || previous.state.esRadio != state.esRadio ||
            previous.state.esCaratulaParaPalette != state.esCaratulaParaPalette) {
            publicationSink.value = MusicArtworkPublication(
                source = MusicArtworkSource(
                    packageName = resolvedPackageName, title = state.titulo, artist = state.artista,
                    album = state.album, revision = revision, profileId = profileId, mediaId = mediaId,
                    contextRevision = state.playbackContextRevision
                ),
                state = state,
                artwork = artwork
            )
        }
        return revision
    }
}
