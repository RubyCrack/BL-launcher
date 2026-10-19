package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient.MediaMetadataSnapshot
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import org.junit.Assert.*
import org.junit.Test

class OemLocalMusicTest {
    private fun localSource(source: Int, controller: String?) =
        MediaSourceResolver.resolve(MediaSourceResolver.input(source, controller)) == MediaSourceResolver.Source.NATIVE_LOCAL

    @Test fun onlyTheLocalSourceAndOemProxyOrAbsentControllerUseOemMetadata() {
        assertTrue(localSource(MediaSourceCatalog.SOURCE_MUSIC, null))
        assertTrue(localSource(MediaSourceCatalog.SOURCE_MUSIC, "com.jancar.services"))
        assertTrue(localSource(MediaSourceCatalog.SOURCE_MUSIC, "com.jancar.music"))
        assertFalse(localSource(MediaSourceCatalog.SOURCE_MUSIC, "com.spotify.music"))
        for (source in listOf(MediaSourceCatalog.SOURCE_NONE, MediaSourceCatalog.SOURCE_RADIO, MediaSourceCatalog.SOURCE_BT_MUSIC)) {
            assertFalse(localSource(source, null))
        }
    }
    @Test fun localPlaybackKeepsItsOwnMetadataProgressAndSourceWithoutInventingControls() {
        val state = OemLocalMusic.state(MediaMetadataSnapshot(name = "USB track", info = "USB artist",
            playState = MediaSourceCatalog.PLAY_STATE_PLAYING, durationMs = 180_000,
            positionMs = 25_000, positionUpdatedAtMs = 100L), 7L)
        assertEquals("USB track", state.titulo)
        assertEquals("USB artist", state.artista)
        assertEquals("com.jancar.music", state.paqueteApp)
        assertEquals(25_000L, state.posicion)
        assertEquals(180_000L, state.duracion)
        assertEquals(100L, state.positionUpdatedAtMs)
        assertEquals(7L, state.playbackContextRevision)
        assertEquals(MetadataOrigin.OEM_LOCAL, state.metadataOrigin)
        assertTrue(state.reproduciendo)
        assertEquals(1f, state.playbackSpeed)
        assertFalse(state.soportaSeek)
        assertFalse(state.soportaShuffle)
        assertFalse(state.soportaRepeat)
    }
    @Test fun unknownOrStoppedPlaybackDoesNotBecomePlayingAndProgressRemainsBounded() {
        val unknown = OemLocalMusic.state(MediaMetadataSnapshot(name = "Title", durationMs = -1, positionMs = -1), 0L)
        assertFalse(unknown.reproduciendo)
        assertEquals(PlaybackStatus.IDLE, unknown.playbackStatus)
        assertEquals(0L, unknown.posicion)
        val stopped = OemLocalMusic.state(MediaMetadataSnapshot(playState = MediaSourceCatalog.PLAY_STATE_STOPPED,
            durationMs = 100, positionMs = 500), 0L)
        assertEquals(PlaybackStatus.PAUSED, stopped.playbackStatus)
        assertEquals(100L, stopped.posicion)
    }
}
