package com.ruben.launcherruby.features.spotify.data

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SpotifyArtworkMetadataTest {
    private val images = """{"images":[{"url":"http://unsafe.test/art","width":300},{"url":"https://i.scdn.co/large","width":640},{"url":"https://i.scdn.co/thumb","width":300}]}"""

    @Test fun trackPageRequestsAndReadsAlbumArtworkWithoutChangingSlots() = runBlocking {
        val request = slot<Request>()
        val http = mockk<SpotifyHttpClient>()
        coEvery { http.execute(capture(request)) } returns SpotifyHttpResponse(200, """{"offset":0,"total":3,"items":[
            {"item":{"id":"1111111111111111111111","type":"track","name":"Song","artists":[],"album":$images,"duration_ms":1000}},
            null,{"item":{"id":"2222222222222222222222","type":"track","name":"No art","duration_ms":0}}]}""", null)
        val page = SpotifyApiClient(http).tracks("fake", "3333333333333333333333", 0)
        assertTrue(request.captured.url.queryParameter("fields")!!.contains("album(images)"))
        assertEquals("https://i.scdn.co/thumb", page.items[0]!!.imageUrl)
        assertNull(page.items[1]); assertNull(page.items[2]!!.imageUrl)
        assertEquals(3, page.items.size)
    }

    @Test fun queueReadsTrackAndEpisodeArtworkAndKeepsUnavailableEntries() = runBlocking {
        val http = mockk<SpotifyHttpClient>()
        coEvery { http.execute(any()) } returns SpotifyHttpResponse(200, """{"currently_playing":
            {"type":"track","name":"Current","album":$images},"queue":[
            {"type":"episode","name":"Episode","images":[{"url":"https://i.scdn.co/podcast","width":300}]},
            null,{"type":"track","name":"No art","album":{"images":[{"url":"http://unsafe.test/art"}]}}]}""", null)
        val queue = SpotifyApiClient(http).queue("fake")
        assertEquals("https://i.scdn.co/thumb", queue.current!!.imageUrl)
        assertEquals("https://i.scdn.co/podcast", queue.upcoming[0]!!.imageUrl)
        assertNull(queue.upcoming[1]); assertNull(queue.upcoming[2]!!.imageUrl)
        assertFalse(queue.current.toString().contains("scdn"))
    }
}
