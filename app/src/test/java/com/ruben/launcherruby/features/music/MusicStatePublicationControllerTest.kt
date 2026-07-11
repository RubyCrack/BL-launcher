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
    private val logs = mutableListOf<String>()
    private var generation = 7L

    private val publisher = MusicStatePublicationController(
        publicationLock = Any(),
        currentGeneration = { generation },
        stateSink = stateFlow,
        artworkSink = artworkFlow,
        applyOptimism = { state -> state.copy(titulo = "optimistic:${state.titulo}") },
        logMetadataTransition = { packageName, origin, status ->
            logs += "$packageName|$origin|$status"
        }
    )

    @Test fun staleGeneration_doesNotPublishStateArtworkOrLogs() {
        val originalState = MusicManager.MusicState(titulo = "old")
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
        assertEquals(listOf("com.jancar.bluetooth|OEM_BLUETOOTH|PLAYING"), logs)
    }
}
