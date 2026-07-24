package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicStatePublicationControllerTest {

    private val stateFlow = MutableStateFlow(MusicManager.MusicState())
    private val artworkFlow = MutableStateFlow<android.graphics.Bitmap?>(null)
    private val publicationFlow = MutableStateFlow(MusicArtworkPublication())
    private val logs = mutableListOf<String>()
    private var generation = 7L

    private val publisher = MusicStatePublicationController(
        publicationLock = Any(),
        currentGeneration = { generation },
        stateSink = stateFlow,
        artworkSink = artworkFlow,
        publicationSink = publicationFlow,
        applyOptimism = { state -> state.copy(titulo = "optimistic:${state.titulo}") },
        logMetadataTransition = { packageName, origin, status ->
            logs += "$packageName|$origin|$status"
        }
    )

    @Test fun staleGeneration_doesNotPublishStateArtworkOrLogs() {
        val originalState = MusicManager.MusicState(titulo = "old")
        val originalPublication = publicationFlow.value
        stateFlow.value = originalState

        publisher.publishController(
            generation = 6L,
            packageName = "com.spotify.music",
            result = MusicStateBuilder.Result(
                state = MusicManager.MusicState(
                    titulo = "new",
                    playbackStatus = PlaybackStatus.PLAYING,
                    metadataOrigin = MetadataOrigin.MEDIA_SESSION
                ),
                caratula = null
            )
        )

        assertEquals(originalState, stateFlow.value)
        assertNull(artworkFlow.value)
        assertEquals(originalPublication, publicationFlow.value)
        assertEquals(emptyList<String>(), logs)
    }

    @Test fun controllerResult_appliesOptimismAndLogsPublishedMetadata() {
        publisher.publishController(
            generation = 7L,
            packageName = "com.spotify.music",
            result = MusicStateBuilder.Result(
                state = MusicManager.MusicState(
                    titulo = "Track",
                    playbackStatus = PlaybackStatus.PLAYING,
                    metadataOrigin = MetadataOrigin.MEDIA_SESSION
                ),
                caratula = null
            )
        )

        assertEquals("optimistic:Track", stateFlow.value.titulo)
        assertEquals("optimistic:Track", publicationFlow.value.state.titulo)
        assertEquals("com.spotify.music", publicationFlow.value.source.packageName)
        assertEquals("optimistic:Track", publicationFlow.value.source.title)
        assertEquals(1L, publicationFlow.value.source.revision)
        assertNull(publicationFlow.value.artwork)
        assertEquals(listOf("com.spotify.music|MEDIA_SESSION|PLAYING"), logs)
    }

    @Test fun bluetoothFallback_clearsArtworkAndLogsPreferredPackage() {
        publisher.publishNoControllerBluetooth(
            generation = 7L,
            state = MusicManager.MusicState(
                titulo = "Bt Track",
                paqueteApp = "com.jancar.bluetooth",
                playbackStatus = PlaybackStatus.PLAYING,
                metadataOrigin = MetadataOrigin.OEM_BLUETOOTH
            ),
            packageName = "com.jancar.bluetooth"
        )

        assertEquals("optimistic:Bt Track", stateFlow.value.titulo)
        assertNull(artworkFlow.value)
        assertEquals("optimistic:Bt Track", publicationFlow.value.state.titulo)
        assertEquals("com.jancar.bluetooth", publicationFlow.value.source.packageName)
        assertEquals(1L, publicationFlow.value.source.revision)
        assertNull(publicationFlow.value.artwork)
        assertEquals(listOf("com.jancar.bluetooth|OEM_BLUETOOTH|PLAYING"), logs)
    }

    @Test fun sequentialPublications_keepStateAndTrackIdentityFromTheSameRevision() {
        publisher.publishController(
            generation = 7L,
            packageName = "com.spotify.music",
            result = MusicStateBuilder.Result(
                state = MusicManager.MusicState(
                    titulo = "First",
                    artista = "Artist A",
                    album = "Album A",
                    paqueteApp = "com.spotify.music"
                ),
                caratula = null
            )
        )
        val first = publicationFlow.value

        publisher.publishController(
            generation = 7L,
            packageName = "deezer.android.app",
            result = MusicStateBuilder.Result(
                state = MusicManager.MusicState(
                    titulo = "Second",
                    artista = "Artist B",
                    album = "Album B",
                    paqueteApp = "deezer.android.app"
                ),
                caratula = null
            )
        )
        val second = publicationFlow.value

        assertEquals("com.spotify.music", first.source.packageName)
        assertEquals("optimistic:First", first.source.title)
        assertEquals(first.state.titulo, first.source.title)
        assertEquals(first.state.artista, first.source.artist)
        assertEquals(first.state.album, first.source.album)
        assertEquals("deezer.android.app", second.source.packageName)
        assertEquals("optimistic:Second", second.source.title)
        assertEquals(first.source.revision + 1L, second.source.revision)
    }

    @Test fun identicalIdleCallbacks_keepRevisionStableForReplay() {
        val idle = MusicStateBuilder.Result(
            state = MusicManager.MusicState(
                titulo = "Track",
                artista = "Artist",
                album = "Album",
                paqueteApp = "com.spotify.music",
                playbackStatus = PlaybackStatus.IDLE
            ),
            caratula = null
        )

        publisher.publishController(7L, "com.spotify.music", idle)
        val first = publicationFlow.value
        publisher.publishController(7L, "com.spotify.music", idle)
        val replay = publicationFlow.value

        assertEquals(first.source, replay.source)
        assertEquals(first.source.revision, replay.source.revision)
    }

    @Test fun artworkIdentityChanges_incrementRevisionIncludingNullTransitions() {
        val revisions = MusicArtworkRevisionState()
        val withoutArtwork = semanticIdentity(artwork = null)
        val firstArtwork = semanticIdentity(
            artwork = MusicArtworkBitmapIdentity(instanceId = 11, generationId = 4)
        )
        val changedGeneration = semanticIdentity(
            artwork = MusicArtworkBitmapIdentity(instanceId = 11, generationId = 5)
        )
        val differentArtwork = semanticIdentity(
            artwork = MusicArtworkBitmapIdentity(instanceId = 12, generationId = 5)
        )

        assertEquals(1L, revisions.revisionFor(withoutArtwork))
        assertEquals(1L, revisions.revisionFor(withoutArtwork))
        assertEquals(2L, revisions.revisionFor(firstArtwork))
        assertEquals(2L, revisions.revisionFor(firstArtwork))
        assertEquals(3L, revisions.revisionFor(changedGeneration))
        assertEquals(4L, revisions.revisionFor(differentArtwork))
        assertEquals(5L, revisions.revisionFor(withoutArtwork))
    }

    private fun semanticIdentity(
        artwork: MusicArtworkBitmapIdentity?
    ) = MusicArtworkSemanticIdentity(
        packageName = "com.spotify.music",
        title = "Track",
        artist = "Artist",
        album = "Album",
        artwork = artwork
    )
}
