package com.ruben.launcherruby.features.music.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicNextTrackResolverTest {
    @Test
    fun activeQueueIdSelectsImmediateNextItem() {
        val result = MusicNextTrackResolver.resolve(
            current = CurrentTrack(activeQueueItemId = 20L),
            queue = listOf(
                track(10L, "first", "Uno", "Artista 1"),
                track(20L, "current", "Dos", "Artista 2"),
                track(30L, "next", "Tres", "Artista 3")
            )
        )

        assertEquals(NextTrack("Tres", "Artista 3"), result)
    }

    @Test
    fun mediaIdIsUsedWhenActiveQueueIdIsUnavailable() {
        val result = MusicNextTrackResolver.resolve(
            current = CurrentTrack(mediaId = "current"),
            queue = listOf(
                track(10L, "current", "Actual", "A"),
                track(20L, "next", "Siguiente", "B")
            )
        )

        assertEquals(NextTrack("Siguiente", "B"), result)
    }

    @Test
    fun normalizedTitleAndArtistProvideUniqueFallback() {
        val result = MusicNextTrackResolver.resolve(
            current = CurrentTrack(title = "  CANCIÓN ACTUAL ", artist = "Artista"),
            queue = listOf(
                track(10L, title = "Canción actual", artist = " artista "),
                track(20L, title = "Después", artist = "Otro")
            )
        )

        assertEquals(NextTrack("Después", "Otro"), result)
    }

    @Test
    fun ambiguousMetadataMatchReturnsNull() {
        val current = CurrentTrack(title = "Misma", artist = "Artista")
        val queue = listOf(
            track(10L, title = "Misma", artist = "Artista"),
            track(20L, title = "Misma", artist = "Artista"),
            track(30L, title = "Después", artist = "Otro")
        )

        assertNull(MusicNextTrackResolver.resolve(current, queue))
    }

    @Test
    fun lastItemAndEmptyQueueReturnNull() {
        val current = CurrentTrack(activeQueueItemId = 10L)

        assertNull(MusicNextTrackResolver.resolve(current, listOf(track(10L))))
        assertNull(MusicNextTrackResolver.resolve(current, emptyList()))
    }

    @Test
    fun nextItemWithOnlyTitleRemainsUseful() {
        val result = MusicNextTrackResolver.resolve(
            current = CurrentTrack(activeQueueItemId = 10L),
            queue = listOf(track(10L), track(20L, title = "Solo título"))
        )

        assertEquals(NextTrack("Solo título", ""), result)
    }

    @Test
    fun nextItemWithoutTitleOrArtistReturnsNull() {
        val current = CurrentTrack(activeQueueItemId = 10L)
        assertNull(MusicNextTrackResolver.resolve(current, listOf(track(10L), track(20L))))
    }

    @Test fun contradictoryQueueAndMediaIdsDoNotPredictTheCurrentTrack() {
        val queue = listOf(track(1, "A", "A"), track(2, "B", "B"), track(3, "C", "C"))
        assertNull(MusicNextTrackResolver.resolve(CurrentTrack(1, "B", "B"), queue))
        assertNull(MusicNextTrackResolver.resolve(CurrentTrack(2, "A", "A"), queue))
        assertEquals(NextTrack("C", ""), MusicNextTrackResolver.resolve(CurrentTrack(2, "B", "B"), queue))
    }

    private fun track(
        queueId: Long,
        mediaId: String = "",
        title: String = "",
        artist: String = ""
    ) = QueueTrack(queueId, mediaId, title, artist)
}
