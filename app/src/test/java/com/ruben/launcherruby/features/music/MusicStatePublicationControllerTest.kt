package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicStatePublicationControllerTest {

    private val stateFlow = MutableStateFlow(MusicManager.MusicState())
    private val publicationFlow = MutableStateFlow(MusicArtworkPublication())
    private val logs = mutableListOf<String>()
    private var generation = 7L

    private val publisher = MusicStatePublicationController(
        publicationLock = Any(),
        currentGeneration = { generation },
        stateSink = stateFlow,
        publicationSink = publicationFlow,
        applyOptimism = { state -> state.copy(titulo = "optimistic:${state.titulo}") },
        logMetadataTransition = { packageName, publication ->
            val state = publication.state
            logs += "$packageName|${state.metadataOrigin}|${state.playbackStatus}|${publication.source.revision}"
        }
    )

    @Test fun nextTrackIsPublishedWithItsCurrentSongAndClearedWithIt() {
        val next = com.ruben.launcherruby.features.music.queue.NextTrack("C", "Artist C")
        publisher.publish(7L, MusicManager.MusicState(titulo = "B", nextTrack = next), "com.spotify.music")
        assertEquals("optimistic:B", stateFlow.value.titulo)
        assertEquals(next, stateFlow.value.nextTrack)
        assertEquals(stateFlow.value, publicationFlow.value.state)
        publisher.publish(6L, MusicManager.MusicState(titulo = "old", nextTrack = null), "com.spotify.music")
        assertEquals(next, stateFlow.value.nextTrack)
        publisher.clear()
        assertNull(stateFlow.value.nextTrack)
    }

    @Test fun staleGeneration_doesNotPublishStateArtworkOrLogs() {
        val originalState = MusicManager.MusicState(titulo = "old")
        val originalPublication = publicationFlow.value
        stateFlow.value = originalState

        publisher.publish(
            generation = 6L,
            packageName = "com.spotify.music",
            state = MusicManager.MusicState(
                titulo = "new",
                playbackStatus = PlaybackStatus.PLAYING,
                metadataOrigin = MetadataOrigin.MEDIA_SESSION
            ),
            artwork = null
        )

        assertEquals(originalState, stateFlow.value)
        assertEquals(originalPublication, publicationFlow.value)
        assertEquals(emptyList<String>(), logs)
    }

    @Test fun normalState_appliesOptimismAndLogsPublishedMetadata() {
        publisher.publish(
            generation = 7L,
            packageName = "com.spotify.music",
            state = MusicManager.MusicState(
                titulo = "Track",
                playbackStatus = PlaybackStatus.PLAYING,
                metadataOrigin = MetadataOrigin.MEDIA_SESSION
            ),
            artwork = null
        )

        assertEquals("optimistic:Track", stateFlow.value.titulo)
        assertEquals("optimistic:Track", publicationFlow.value.state.titulo)
        assertEquals("com.spotify.music", publicationFlow.value.source.packageName)
        assertEquals("optimistic:Track", publicationFlow.value.source.title)
        assertEquals(1L, publicationFlow.value.source.revision)
        assertNull(publicationFlow.value.artwork)
        assertEquals(listOf("com.spotify.music|MEDIA_SESSION|PLAYING|1"), logs)
    }

    @Test fun bluetoothFallback_clearsArtworkAndLogsPreferredPackage() {
        publisher.publish(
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
        assertEquals("optimistic:Bt Track", publicationFlow.value.state.titulo)
        assertEquals("com.jancar.bluetooth", publicationFlow.value.source.packageName)
        assertEquals(1L, publicationFlow.value.source.revision)
        assertNull(publicationFlow.value.artwork)
        assertEquals(listOf("com.jancar.bluetooth|OEM_BLUETOOTH|PLAYING|1"), logs)
    }

    @Test fun sequentialPublications_keepStateAndTrackIdentityFromTheSameRevision() {
        publisher.publish(
            generation = 7L,
            packageName = "com.spotify.music",
            state = MusicManager.MusicState(
                titulo = "First",
                artista = "Artist A",
                album = "Album A",
                paqueteApp = "com.spotify.music"
            ),
            artwork = null
        )
        val first = publicationFlow.value

        publisher.publish(
            generation = 7L,
            packageName = "deezer.android.app",
            state = MusicManager.MusicState(
                titulo = "Second",
                artista = "Artist B",
                album = "Album B",
                paqueteApp = "deezer.android.app"
            ),
            artwork = null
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
        val idle = MusicManager.MusicState(
            titulo = "Track",
            artista = "Artist",
            album = "Album",
            paqueteApp = "com.spotify.music",
            playbackStatus = PlaybackStatus.IDLE
        )

        publisher.publish(7L, idle, "com.spotify.music")
        val first = publicationFlow.value
        publisher.publish(7L, idle, "com.spotify.music")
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
