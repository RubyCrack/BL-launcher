package com.ruben.launcherruby.features.spotify.data

internal class SpotifyPlaylist(val id: String, val name: String) {
    override fun toString() = "SpotifyPlaylist(redacted)"
}
internal class SpotifyPlaylistPage(val offset: Int, val total: Int, val items: List<SpotifyPlaylist?>, val hasNext: Boolean)
internal data class SpotifyPlaybackContext(val available: Boolean, val controllable: Boolean, val playlistId: String?) {
    override fun toString() = "SpotifyPlaybackContext(available=$available, controllable=$controllable)"
}
internal interface SpotifyLibraryGateway {
    suspend fun playlists(accessToken: String, offset: Int): SpotifyPlaylistPage
    suspend fun playback(accessToken: String): SpotifyPlaybackContext
    suspend fun playlistName(accessToken: String, playlistId: String): String
    suspend fun play(accessToken: String, playlistId: String)
}
