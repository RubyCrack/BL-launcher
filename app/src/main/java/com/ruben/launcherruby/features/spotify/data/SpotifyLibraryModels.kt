package com.ruben.launcherruby.features.spotify.data

internal class SpotifyPlaylist(val id: String, val name: String, val imageUrl: String? = null, val description: String? = null) {
    override fun toString() = "SpotifyPlaylist(redacted)"
}
internal class SpotifyPlaylistPage(val offset: Int, val total: Int, val items: List<SpotifyPlaylist?>, val hasNext: Boolean)
internal data class SpotifyPlaybackContext(val available: Boolean, val controllable: Boolean, val playlistId: String?, val trackId: String? = null, val deviceName: String? = null) {
    override fun toString() = "SpotifyPlaybackContext(available=$available, controllable=$controllable)"
}
internal class SpotifyQueueItem(val title: String, val subtitle: String, val imageUrl: String? = null) {
    override fun toString() = "SpotifyQueueItem(redacted)"
}
internal class SpotifyQueue(val current: SpotifyQueueItem?, val upcoming: List<SpotifyQueueItem?>) {
    override fun toString() = "SpotifyQueue(size=${upcoming.size}, content=redacted)"
}
internal class SpotifyTrackItem(val id: String, val title: String, val artist: String, val durationMs: Long, val playable: Boolean = true, val imageUrl: String? = null) {
    override fun toString() = "SpotifyTrackItem(redacted)"
}
internal class SpotifyTrackPage(val offset: Int, val total: Int, val items: List<SpotifyTrackItem?>, val hasNext: Boolean)
internal interface SpotifyLibraryGateway {
    suspend fun playlists(accessToken: String, offset: Int): SpotifyPlaylistPage
    suspend fun playback(accessToken: String): SpotifyPlaybackContext
    suspend fun playlistName(accessToken: String, playlistId: String): String
    suspend fun play(accessToken: String, playlistId: String)
    suspend fun queue(accessToken: String): SpotifyQueue
    suspend fun skipNext(accessToken: String)
    suspend fun tracks(accessToken: String, playlistId: String, offset: Int): SpotifyTrackPage
    suspend fun playTrack(accessToken: String, playlistId: String, position: Int)
}
