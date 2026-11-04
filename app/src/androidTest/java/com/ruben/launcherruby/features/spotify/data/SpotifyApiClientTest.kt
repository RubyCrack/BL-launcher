package com.ruben.launcherruby.features.spotify.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpotifyApiClientTest {
    private class Transport(var code: Int = 200, var body: String = "") : Call.Factory {
        val requests = mutableListOf<Request>()
        override fun newCall(request: Request): Call {
            requests += request
            return object : Call {
                var cancelled = false
                override fun request() = request
                override fun execute(): Response = error("sync forbidden")
                override fun enqueue(responseCallback: Callback) { responseCallback.onResponse(this, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(code).message("fixture").body(body.toResponseBody()).build()) }
                override fun cancel() { cancelled = true }
                override fun isExecuted() = true
                override fun isCanceled() = cancelled
                override fun timeout() = Timeout()
                override fun clone(): Call = newCall(request)
            }
        }
    }
    @Test fun nullSlotsKeepOffsetsAndRequestUsesFixedHost() = runBlocking {
        val t = Transport(body = """{"offset":20,"total":22,"items":[null,{"id":"1111111111111111111111","name":"Other"}],"next":null}""")
        val result = SpotifyApiClient(SpotifyHttpClient(t)).playlists("fake",20)
        assertEquals(20,result.offset); assertEquals(22,result.total); assertEquals(2,result.items.size); assertNull(result.items[0]); assertFalse(result.hasNext)
        assertEquals("https://api.spotify.com/v1/me/playlists?limit=20&offset=20", t.requests.single().url.toString())
        assertEquals("Bearer fake", t.requests.single().header("Authorization"))
    }
    @Test fun playUsesContextAndDefaultActiveDeviceAndDoesNotReplayNetworkFailure() = runBlocking {
        val t = Transport(204); val client = SpotifyApiClient(SpotifyHttpClient(t))
        client.play("fake","1111111111111111111111")
        val request=t.requests.single(); val buffer=Buffer(); request.body!!.writeTo(buffer)
        assertEquals("PUT",request.method); assertEquals("/v1/me/player/play",request.url.encodedPath); assertNull(request.url.query)
        val body=org.json.JSONObject(buffer.readUtf8()); assertEquals(1,body.length()); assertEquals("spotify:playlist:1111111111111111111111",body.getString("context_uri"))
        t.code=503
        try { client.play("fake","1111111111111111111111"); fail() } catch(e:SpotifyRequestException) { assertEquals(SpotifyFailure.NETWORK,e.failure) }
        assertEquals(2,t.requests.size)
    }
    @Test fun contextSupportsPlaylistAlbumIdleAndRestrictedDevices() = runBlocking {
        val t=Transport(body="""{"device":{"is_active":true,"is_restricted":false,"name":" Móvil "},"context":{"type":"playlist","uri":"spotify:playlist:1111111111111111111111"}}""")
        val client=SpotifyApiClient(SpotifyHttpClient(t)); val playlist=client.playback("fake")
        assertTrue(playlist.controllable); assertEquals("1111111111111111111111",playlist.playlistId)
        assertEquals("Móvil", playlist.deviceName)
        t.body="""{"device":{"is_active":true,"is_restricted":true},"context":{"type":"album","uri":"spotify:album:1111111111111111111111"}}"""
        val album=client.playback("fake"); assertFalse(album.controllable); assertNull(album.playlistId); assertNull(album.deviceName)
        t.code=204; assertFalse(client.playback("fake").available)
    }
    @Test fun errorAndMalformedPayloadDoNotBecomeEmptyLists() = runBlocking {
        val t=Transport(); val client=SpotifyApiClient(SpotifyHttpClient(t))
        for ((code, failure) in listOf(401 to SpotifyFailure.RECONNECT_REQUIRED,403 to SpotifyFailure.FORBIDDEN,429 to SpotifyFailure.RATE_LIMITED,404 to SpotifyFailure.NOT_FOUND,200 to SpotifyFailure.INVALID_RESPONSE)) {
            t.code=code; t.body="{}"
            try { client.playlists("fake",0); fail() } catch(e:SpotifyRequestException) { assertEquals(failure,e.failure) }
        }
        t.code=404
        try { client.play("fake","1111111111111111111111"); fail() } catch(e:SpotifyRequestException) { assertEquals(SpotifyFailure.NO_ACTIVE_DEVICE,e.failure) }
    }
    @Test fun queuePreservesDuplicatesMissingSlotsAndPodcastMetadata() = runBlocking {
        val t=Transport(body="""{"currently_playing":{"type":"track","name":"Actual","artists":[{"name":"Uno"},{"name":"Dos"}]},
            "queue":[{"type":"track","name":"Repetida","artists":[{"name":"Artista"}]},
            {"type":"track","name":"Repetida","artists":[{"name":"Artista"}]},
            {"type":"episode","name":"Episodio","show":{"name":"Mi podcast"}},null,{"type":"future"},
            {"type":"track","name":"Sin artista","artists":[{"name":null}]}]}""")
        val queue=SpotifyApiClient(SpotifyHttpClient(t)).queue("fake")
        assertEquals("Actual",queue.current!!.title); assertEquals("Uno, Dos",queue.current!!.subtitle)
        assertEquals(6,queue.upcoming.size); assertEquals("Repetida",queue.upcoming[0]!!.title)
        assertEquals("Repetida",queue.upcoming[1]!!.title); assertEquals("Mi podcast",queue.upcoming[2]!!.subtitle)
        assertNull(queue.upcoming[3]); assertNull(queue.upcoming[4])
        assertEquals("Artista no disponible",queue.upcoming[5]!!.subtitle)
        assertEquals("GET",t.requests.single().method); assertEquals("/v1/me/player/queue",t.requests.single().url.encodedPath)
        assertNull(t.requests.single().url.query)
    }
    @Test fun emptyQueueRemainsSuccessfulAndMalformedQueueRemainsAnError() = runBlocking {
        val t=Transport(body="""{"currently_playing":null,"queue":[]}"""); val client=SpotifyApiClient(SpotifyHttpClient(t))
        val queue=client.queue("fake"); assertNull(queue.current); assertTrue(queue.upcoming.isEmpty())
        for(payload in listOf("{}","""{"currently_playing":null,"queue":{}}""",
            """{"currently_playing":{"type":"track"},"queue":[]}""",
            """{"currently_playing":{"type":"track","name":null},"queue":[]}""")) {
            t.body=payload
            try { client.queue("fake"); fail("malformed queue accepted") }
            catch(e:SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE,e.failure) }
        }
    }
    @Test fun skipNextTargetsActiveDeviceAndDoesNotRetryFailedCommand() = runBlocking {
        val t=Transport(204); val client=SpotifyApiClient(SpotifyHttpClient(t)); client.skipNext("fake")
        val request=t.requests.single(); assertEquals("POST",request.method)
        assertEquals("/v1/me/player/next",request.url.encodedPath); assertNull(request.url.query)
        assertEquals(0,request.body!!.contentLength())
        t.code=503
        try { client.skipNext("fake"); fail() } catch(e:SpotifyRequestException) { assertEquals(SpotifyFailure.NETWORK,e.failure) }
        assertEquals(2,t.requests.size)
        t.code=404
        try { client.skipNext("fake"); fail() } catch(e:SpotifyRequestException) { assertEquals(SpotifyFailure.NO_ACTIVE_DEVICE,e.failure) }
        assertEquals(3,t.requests.size)
    }

    @Test fun playlistImagesAreOptionalAndChooseHttpsArtworkClosestToThreeHundredPixels() = runBlocking {
        val t = Transport(body = """{"offset":0,"total":3,"items":[
            {"id":"1111111111111111111111","name":"Ruta","description":"<p>Ruta &amp; <b>Rock</b></p>","images":[
                {"width":300,"url":"http://i.scdn.co/insecure"},
                {"width":640,"url":"https://i.scdn.co/large"},
                {"width":250,"url":"https://i.scdn.co/small"},
                {"width":310,"url":"https://i.scdn.co/closest"}]},
            {"id":"2222222222222222222222","name":"Sin carátula"},
            {"id":"3333333333333333333333","name":"Vacía","description":null,"images":[]}]}""")
        val page = SpotifyApiClient(SpotifyHttpClient(t)).playlists("fake", 0)
        assertEquals("https://i.scdn.co/closest", page.items[0]!!.imageUrl)
        assertEquals("Ruta & Rock", page.items[0]!!.description!!.trim())
        assertFalse(page.items[0]!!.description!!.contains('<'))
        assertNull(page.items[1]!!.imageUrl); assertNull(page.items[1]!!.description)
        assertNull(page.items[2]!!.imageUrl); assertNull(page.items[2]!!.description)
    }

    @Test fun playlistItemPagesKeepAbsoluteSlotsAndDuplicatesWhileExcludingLocalTracksAndEpisodes() = runBlocking {
        val song = """{"id":"1111111111111111111111","type":"track","name":"Repetida","artists":[{"name":"Uno"},{"name":"Dos"}],"duration_ms":123456}"""
        val t = Transport(body = """{"offset":20,"total":27,"items":[
            {"item":$song},{"item":$song},null,{"item":null},
            {"is_local":true,"item":$song},
            {"item":{"type":"episode","id":"2222222222222222222222","name":"Podcast"}},
            {"item":{"id":"3333333333333333333333","type":"track","name":"No disponible","artists":[],"duration_ms":0,"is_playable":false}}]}""")
        val page = SpotifyApiClient(SpotifyHttpClient(t)).tracks("fake", "4444444444444444444444", 20)
        assertEquals(20, page.offset); assertEquals(27, page.total); assertFalse(page.hasNext)
        assertEquals(7, page.items.size)
        assertEquals("1111111111111111111111", page.items[0]!!.id)
        assertEquals(page.items[0]!!.id, page.items[1]!!.id)
        assertEquals("Repetida", page.items[0]!!.title)
        assertEquals("Uno, Dos", page.items[0]!!.artist)
        assertEquals(123456L, page.items[0]!!.durationMs)
        assertTrue(page.items[0]!!.playable)
        for (index in 2..5) assertNull("slot $index must keep its position", page.items[index])
        assertFalse(page.items[6]!!.playable)
        assertEquals("Artista no disponible", page.items[6]!!.artist)
        val request = t.requests.single()
        assertEquals("GET", request.method)
        assertEquals("https", request.url.scheme); assertEquals("api.spotify.com", request.url.host)
        assertEquals("/v1/playlists/4444444444444444444444/items", request.url.encodedPath)
        assertEquals("20", request.url.queryParameter("limit")); assertEquals("20", request.url.queryParameter("offset"))
        assertEquals("offset,total,next,items(is_local,item(id,type,name,artists(name),album(images),duration_ms,is_playable))",
            request.url.queryParameter("fields"))
        assertEquals("Bearer fake", request.header("Authorization"))
    }

    @Test fun itemPagesRejectMalformedOffsetsAndPrematureEmptyPages() = runBlocking {
        val t = Transport(); val client = SpotifyApiClient(SpotifyHttpClient(t))
        for (offset in listOf("0", "-1", "20.5", "\"20\"", "null")) {
            t.body = """{"offset":$offset,"total":20,"items":[]}"""
            try { client.tracks("fake", "1111111111111111111111", 20); fail("invalid offset accepted: $offset") }
            catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, e.failure) }
            try { client.playlists("fake", 20); fail("invalid playlist offset accepted: $offset") }
            catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, e.failure) }
        }
        t.body = """{"offset":20,"total":21,"items":[]}"""
        try { client.tracks("fake", "1111111111111111111111", 20); fail("premature empty track page accepted") }
        catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, e.failure) }
        try { client.playlists("fake", 20); fail("premature empty playlist page accepted") }
        catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, e.failure) }
        t.body = """{"offset":20,"total":20,"items":[]}"""
        val complete = client.tracks("fake", "1111111111111111111111", 20)
        assertTrue(complete.items.isEmpty()); assertFalse(complete.hasNext)
    }

    @Test fun currentTrackIdRequiresAValidTrackAndDoesNotTreatEpisodesAsTracks() = runBlocking {
        val t = Transport(body = """{"device":{"is_active":true,"is_restricted":false},"item":{"type":"track","id":"1111111111111111111111"}}""")
        val client = SpotifyApiClient(SpotifyHttpClient(t))
        val playback = client.playback("fake")
        assertTrue(playback.available); assertTrue(playback.controllable)
        assertEquals("1111111111111111111111", playback.trackId)
        for (item in listOf("""{"type":"track","id":"invalid"}""", """{"type":"track","id":null}""",
            """{"type":"track"}""", """{"type":"episode","id":"1111111111111111111111"}""", "null")) {
            t.body = """{"item":$item}"""
            assertNull(client.playback("fake").trackId)
        }
    }

    @Test fun playTrackSendsOnlyPlaylistContextAndAbsolutePositionToActiveDevice() = runBlocking {
        val t = Transport(204); val client = SpotifyApiClient(SpotifyHttpClient(t))
        client.playTrack("fake", "1111111111111111111111", 37)
        val request = t.requests.single(); val buffer = Buffer(); request.body!!.writeTo(buffer)
        assertEquals("PUT", request.method); assertEquals("/v1/me/player/play", request.url.encodedPath)
        assertNull(request.url.query); assertEquals("Bearer fake", request.header("Authorization"))
        val payload = org.json.JSONObject(buffer.readUtf8())
        assertEquals(2, payload.length())
        assertEquals("spotify:playlist:1111111111111111111111", payload.getString("context_uri"))
        assertEquals(1, payload.getJSONObject("offset").length())
        assertEquals(37, payload.getJSONObject("offset").getInt("position"))
    }

    @Test fun forbiddenTrackReadAndPlaybackRemainErrorsWithoutRetryOrEmptySuccess() = runBlocking {
        val t = Transport(403, "{}"); val client = SpotifyApiClient(SpotifyHttpClient(t))
        try { client.tracks("fake", "1111111111111111111111", 0); fail("forbidden items became success") }
        catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.FORBIDDEN, e.failure) }
        try { client.playTrack("fake", "1111111111111111111111", 37); fail("forbidden playback became success") }
        catch (e: SpotifyRequestException) { assertEquals(SpotifyFailure.FORBIDDEN, e.failure) }
        assertEquals(2, t.requests.size)
    }
}
