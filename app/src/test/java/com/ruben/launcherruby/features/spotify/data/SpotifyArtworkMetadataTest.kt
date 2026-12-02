package com.ruben.launcherruby.features.spotify.data

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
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

    @Test fun trackPageRequestsAndReadsAlbumArtworkWithoutChangingSlots() = runTest {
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

    @Test fun queueReadsTrackAndEpisodeArtworkAndKeepsUnavailableEntries() = runTest {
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

    @Test fun playbackCommandsAcceptHttp200AndTracksHandleShrunkPagesAndNullTrackId() = runTest {
        val http = mockk<SpotifyHttpClient>()
        coEvery { http.execute(match { it.method == "PUT" || it.method == "POST" }) } returns
            SpotifyHttpResponse(200, "", null)
        coEvery { http.execute(match { it.url.encodedPath.endsWith("/items") && it.url.queryParameter("offset") == "20" }) } returns
            SpotifyHttpResponse(200, """{"offset":20,"total":15,"items":[]}""", null)
        coEvery { http.execute(match { it.url.encodedPath.endsWith("/items") && it.url.queryParameter("offset") == "0" }) } returns
            SpotifyHttpResponse(200, """{"offset":0,"total":2,"items":[
                {"item":{"id":null,"type":"track","name":"Unavailable","duration_ms":1000}},
                {"item":{"id":"1111111111111111111111","type":"track","name":"OK","artists":[{"name":" "},{"name":"Artist"}],"duration_ms":2000}}]}""", null)
        val client = SpotifyApiClient(http)
        client.play("fake", "1111111111111111111111")
        client.skipNext("fake")
        client.playTrack("fake", "1111111111111111111111", 0)
        assertTrue(client.tracks("fake", "1111111111111111111111", 20).items.isEmpty())
        val page = client.tracks("fake", "1111111111111111111111", 0)
        assertNull(page.items[0])
        assertEquals("OK", page.items[1]?.title)
        assertEquals("Artist", page.items[1]?.artist)
    }
}
