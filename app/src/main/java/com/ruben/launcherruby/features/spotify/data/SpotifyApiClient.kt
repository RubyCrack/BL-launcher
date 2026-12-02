package com.ruben.launcherruby.features.spotify.data

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal class SpotifyApiClient(private val http: SpotifyHttpClient = SpotifyHttpClient()) : SpotifyLibraryGateway {
    override suspend fun playlists(accessToken: String, offset: Int): SpotifyPlaylistPage = withContext(DispatcherProvider.network) {
        require(offset in 0..100_000 && offset % 20 == 0)
        parse {
            val json = JSONObject(body(request(accessToken, "/me/playlists?limit=20&offset=$offset")))
            val actualOffset = integer(json, "offset"); val total = integer(json, "total")
            require(actualOffset == offset)
            val items = json.getJSONArray("items"); require(items.length() <= 20)
            val slots = (0 until items.length()).map { i ->
                if (items.isNull(i)) null else {
                    val item = items.getJSONObject(i)
                    val image=artworkUrl(item)
                    val description=(item.opt("description") as? String)?.take(2_000)?.let {
                        cleanText(android.text.Html.fromHtml(it,android.text.Html.FROM_HTML_MODE_LEGACY).toString()).ifBlank { null }
                    }
                    SpotifyPlaylist(id(item.getString("id")), name(item.opt("name") as? String ?: ""), image, description)
                }
            }
            require(offset + slots.size <= total || slots.isEmpty())
            require(slots.isNotEmpty() || offset >= total)
            SpotifyPlaylistPage(offset, total, slots, offset + slots.size < total)
        }
    }
    override suspend fun playback(accessToken: String): SpotifyPlaybackContext = withContext(DispatcherProvider.network) {
        val response = request(accessToken, "/me/player")
        if (response.status == 204) SpotifyPlaybackContext(false, false, null) else parse {
            val json = JSONObject(body(response)); val device = json.optJSONObject("device")
            val context = json.optJSONObject("context")
            val playlistId = if (context?.optString("type") == "playlist") {
                (context.opt("uri") as? String)?.substringAfterLast(":playlist:", "")?.takeIf { ID_REGEX.matches(it) }
            } else null
            val track=json.optJSONObject("item")?.takeIf { it.optString("type")=="track" }?.opt("id") as? String
            SpotifyPlaybackContext(true, device?.optBoolean("is_active") == true && !device.optBoolean("is_restricted", true), playlistId,
                track?.takeIf { it.matches(ID_REGEX) },
                (device?.opt("name") as? String)?.let(::cleanText)?.trim()?.take(200)?.takeIf(String::isNotBlank))
        }
    }
    override suspend fun playlistName(accessToken: String, playlistId: String): String = withContext(DispatcherProvider.network) {
        id(playlistId)
        parse {
            val json = JSONObject(body(request(accessToken, "/playlists/$playlistId?fields=id,name")))
            require(json.getString("id") == playlistId); name(json.opt("name") as? String ?: "")
        }
    }
    override suspend fun play(accessToken: String, playlistId: String) = withContext(DispatcherProvider.network) {
        id(playlistId)
        val payload = JSONObject().put("context_uri", "spotify:playlist:$playlistId").toString()
        val response = http.execute(builder(accessToken, "/me/player/play").put(payload.toRequestBody("application/json".toMediaType())).build())
        if (response.status !in 200..204) throw failure(response, playing = true)
    }
    override suspend fun queue(accessToken: String): SpotifyQueue = withContext(DispatcherProvider.network) {
        parse {
            val json=JSONObject(body(request(accessToken,"/me/player/queue")))
            require(json.has("currently_playing"))
            val items=json.getJSONArray("queue")
            SpotifyQueue(if(json.isNull("currently_playing")) null else queueItem(json.getJSONObject("currently_playing")),
                (0 until items.length()).map { if(items.isNull(it)) null else queueItem(items.getJSONObject(it)) })
        }
    }
    override suspend fun skipNext(accessToken: String) = withContext(DispatcherProvider.network) {
        val response=http.execute(builder(accessToken,"/me/player/next").post("".toRequestBody(null)).build())
        if(response.status !in 200..204) throw failure(response,playing=true)
    }
    override suspend fun tracks(accessToken: String, playlistId: String, offset: Int): SpotifyTrackPage = withContext(DispatcherProvider.network) {
        id(playlistId); require(offset in 0..100_000 && offset%20==0)
        parse {
            val fields="offset,total,next,items(is_local,item(id,type,name,artists(name),album(images),duration_ms,is_playable))"
            val json=JSONObject(body(request(accessToken,"/playlists/$playlistId/items?limit=20&offset=$offset&fields=$fields")))
            require(integer(json,"offset")==offset)
            val total=integer(json,"total"); val items=json.getJSONArray("items"); require(items.length()<=20)
            val rows=(0 until items.length()).map { index ->
                val wrapper=items.optJSONObject(index)
                val track=wrapper?.optJSONObject("item") ?: wrapper?.optJSONObject("track")
                val trackId=(track?.opt("id") as? String)?.takeIf { it.matches(ID_REGEX) }
                val duration=track?.let { optNonNegativeInt(it,"duration_ms") }
                if(track==null || wrapper.optBoolean("is_local") || track.optString("type")!="track" ||
                    trackId==null || duration==null) null
                else SpotifyTrackItem(trackId, cleanText((track.opt("name") as? String).orEmpty()).ifBlank { "Sin título" },
                    track.optJSONArray("artists")?.let { artists -> cleanText((0 until artists.length())
                        .mapNotNull { artists.optJSONObject(it)?.opt("name") as? String }
                        .filter { it.isNotBlank() }.joinToString(", ")) }.orEmpty().ifBlank { "Artista no disponible" },
                    duration.toLong(),track.optBoolean("is_playable",true),artworkUrl(track.optJSONObject("album")))
            }
            require((offset+rows.size<=total || rows.isEmpty()) && (rows.isNotEmpty() || offset>=total))
            SpotifyTrackPage(offset,total,rows,offset+rows.size<total)
        }
    }
    override suspend fun playTrack(accessToken: String, playlistId: String, position: Int) = withContext(DispatcherProvider.network) {
        id(playlistId); require(position in 0..100_000)
        val payload=JSONObject().put("context_uri","spotify:playlist:$playlistId")
            .put("offset",JSONObject().put("position",position)).toString()
        val response=http.execute(builder(accessToken,"/me/player/play").put(payload.toRequestBody("application/json".toMediaType())).build())
        if(response.status !in 200..204) throw failure(response,playing=true)
    }
    private fun queueItem(item: JSONObject): SpotifyQueueItem? {
        val type=item.getString("type")
        if(type!="track" && type!="episode") return null
        val rawTitle=item.get("name"); require(rawTitle is String)
        val title=cleanText(rawTitle).ifBlank { "Sin título" }
        val subtitle=if(type=="episode") cleanText((item.optJSONObject("show")?.opt("name") as? String).orEmpty()).ifBlank { "Podcast" }
            else item.optJSONArray("artists")?.let { artists ->
                cleanText((0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.opt("name") as? String }
                    .filter { it.isNotBlank() }.joinToString(", "))
            }.orEmpty().ifBlank { "Artista no disponible" }
        return SpotifyQueueItem(title,subtitle,artworkUrl(if(type=="episode") item else item.optJSONObject("album")))
    }
    private fun artworkUrl(item: JSONObject?): String? {
        val images=item?.optJSONArray("images") ?: return null
        return (0 until images.length()).mapNotNull { images.optJSONObject(it) }
            .filter { it.optString("url").startsWith("https://") }
            .minByOrNull { kotlin.math.abs(it.optInt("width",300)-300) }?.optString("url")
    }
    private fun builder(token: String, path: String) = SpotifyHttpClient.bearerRequest(token, path)
    private suspend fun request(token: String, path: String) = http.execute(builder(token, path).build())
    private fun body(response: SpotifyHttpResponse): String {
        if (response.status != 200) throw failure(response)
        return response.body ?: throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
    }
    private fun failure(response: SpotifyHttpResponse, playing: Boolean = false) =
        SpotifyHttpClient.webApiFailure(response, playing)
    private fun id(value: String): String = value.also { require(it.matches(ID_REGEX)) }
    private fun cleanText(value: String) = SpotifyHttpClient.cleanText(value)
    private fun name(value: String) = cleanText(value).ifBlank { "Playlist" }
    private fun integer(json: JSONObject, key: String): Int {
        val raw = json.get(key) as? Number ?: error("integer expected")
        return raw.toInt().also { require(it >= 0 && raw.toDouble() == it.toDouble()) }
    }
    private fun optNonNegativeInt(json: JSONObject, key: String): Int? {
        val raw = json.opt(key) as? Number ?: return null
        return raw.toInt().takeIf { it >= 0 && raw.toDouble() == it.toDouble() }
    }
    private inline fun <T> parse(block: () -> T): T = try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: SpotifyRequestException) { throw e }
        catch (_: Exception) { throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE) }
    private companion object {
        val ID_REGEX = Regex("[A-Za-z0-9]{22}")
    }
}
