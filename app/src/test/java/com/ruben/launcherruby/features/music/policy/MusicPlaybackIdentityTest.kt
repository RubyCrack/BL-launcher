package com.ruben.launcherruby.features.music.policy

import com.ruben.launcherruby.features.music.MusicManager.MusicState
import org.junit.Assert.*
import org.junit.Test

class MusicPlaybackIdentityTest {
    @Test fun presentationOnlyChangeKeepsIdentity() {
        val state = MusicState(mediaId = "track-1", titulo = "Title", artista = "Artist", paqueteApp = "player",
            metadataOrigin = MetadataOrigin.MEDIA_SESSION)
        assertEquals(state.playbackIdentity(), state.copy(titulo = "Corrected", artista = "Corrected artist", appName = "New label").playbackIdentity())
        assertEquals(state.playbackIdentity(), state.copy(posicion = 5_000, duracion = 30_000, reproduciendo = true).playbackIdentity())
    }

    @Test fun missingMediaIdUsesTrackLabels() {
        val state = MusicState(titulo = "A", artista = "Artist", album = "Album", paqueteApp = "player")
        assertNotEquals(state.playbackIdentity(), state.copy(titulo = "B").playbackIdentity())
        assertEquals(state.playbackIdentity(), state.copy(appName = "New label").playbackIdentity())
    }

    @Test fun trackSessionSourceProfileAndRadioChangesBreakIdentity() {
        val state = MusicState(mediaId = "A", paqueteApp = "player", playbackContextRevision = 1,
            metadataOrigin = MetadataOrigin.MEDIA_SESSION)
        for (replacement in listOf(state.copy(mediaId = "B"), state.copy(paqueteApp = "other"),
            state.copy(playbackContextRevision = 2), state.copy(esRadio = true))) {
            assertNotEquals(state.playbackIdentity(), replacement.playbackIdentity())
        }
    }

    @Test fun oemAndCachedTracksDoNotUseAnUnrelatedSessionMediaId() {
        for (origin in listOf(MetadataOrigin.OEM_BLUETOOTH, MetadataOrigin.CACHE, MetadataOrigin.NONE)) {
            val state = MusicState(mediaId = "stale-controller-id", titulo = "A", metadataOrigin = origin)
            assertNotEquals(state.playbackIdentity(), state.copy(titulo = "B").playbackIdentity())
            assertEquals("", state.playbackIdentity().mediaId)
        }
    }

    @Test fun oemLocalMediaIdDistinguishesIdenticalTags() {
        val first = MusicState(mediaId = "oem:0:0:4:SameArtist", titulo = "Same", artista = "Artist",
            metadataOrigin = MetadataOrigin.OEM_LOCAL)
        val second = first.copy(mediaId = "oem:0:1:4:SameArtist")
        assertNotEquals(first.playbackIdentity(), second.playbackIdentity())
        assertEquals(first.mediaId, first.playbackIdentity().mediaId)
    }
}
