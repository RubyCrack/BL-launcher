package com.ruben.launcherruby.features.music.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicNextTrackPublicationCacheTest {
    private data class SessionToken(val id: Int)
    private val current = CurrentTrack(1L, "current", "Actual", "Artista")
    private fun queue(nextTitle: String = "Después") = listOf(
        QueueTrack(1L, "current", "Actual", "Artista"),
        QueueTrack(2L, "next", nextTitle, "Otro")
    )

    @Test fun repeatedMetadataAndPlaybackCallbacksDoNotReadOrMapQueueAgain() {
        val cache = MusicNextTrackPublicationCache()
        var mappings = 0
        repeat(100) {
            assertEquals(
                NextTrack("Después", "Otro"),
                cache.resolve(SessionToken(1), current.copy()) { mappings++; queue() }
            )
        }
        assertEquals(1, mappings)
    }

    @Test fun queueCallbackRefreshesNextTrackWithUnchangedCurrentMetadata() {
        val cache = MusicNextTrackPublicationCache()
        cache.resolve(SessionToken(1), current) { queue("Anterior") }

        assertEquals(
            NextTrack("Nueva siguiente", "Otro"),
            cache.resolve(SessionToken(1), current, queueChanged = true) { queue("Nueva siguiente") }
        )
        assertEquals(
            NextTrack("Nueva siguiente", "Otro"),
            cache.resolve(SessionToken(1), current) { error("Queue must remain deferred") }
        )
    }

    @Test fun everyCurrentTrackIdentityFieldTriggersRecomputation() {
        val variations = listOf(
            current.copy(activeQueueItemId = 2L),
            current.copy(mediaId = "different"),
            current.copy(title = "Different title"),
            current.copy(artist = "Different artist")
        )
        variations.forEach { changed ->
            val cache = MusicNextTrackPublicationCache()
            var mappings = 0
            cache.resolve(SessionToken(1), current) { mappings++; queue() }
            cache.resolve(SessionToken(1), changed) { mappings++; queue() }
            assertEquals("Changed $changed must refresh", 2, mappings)
        }
    }

    @Test fun differentSessionWithIdenticalMetadataCannotReusePreviousResult() {
        val cache = MusicNextTrackPublicationCache()
        cache.resolve(SessionToken(1), current) { queue("Sesión A") }

        assertEquals(
            NextTrack("Sesión B", "Otro"),
            cache.resolve(SessionToken(2), current) { queue("Sesión B") }
        )
    }

    @Test fun nullResultIsCachedUntilAnExplicitQueueUpdate() {
        val cache = MusicNextTrackPublicationCache()
        var mappings = 0
        repeat(100) {
            assertNull(cache.resolve(SessionToken(1), current) { mappings++; emptyList() })
        }
        assertEquals(1, mappings)

        assertEquals(
            NextTrack("Después", "Otro"),
            cache.resolve(SessionToken(1), current, queueChanged = true) { queue() }
        )
    }

    @Test fun clearDiscardsSessionAndResultForStopNullOrRadioTransitions() {
        val cache = MusicNextTrackPublicationCache()
        cache.resolve(SessionToken(1), current) { queue("Antigua") }
        cache.clear()

        assertNull(cache.resolve(SessionToken(1), current) { emptyList() })
        cache.clear()
        assertEquals(
            NextTrack("Después", "Otro"),
            cache.resolve(SessionToken(1), current) { queue() }
        )
    }
}
