package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
import com.ruben.launcherruby.features.spotify.data.SpotifyPlaylist
import com.ruben.launcherruby.features.spotify.data.SpotifyQueue
import com.ruben.launcherruby.features.spotify.data.SpotifyTrackItem

internal enum class SpotifyLibraryTab { PLAYLISTS, QUEUE }

internal data class SpotifyLibraryUiState(
    val visible: Boolean = false, val loading: Boolean = false, val sending: Boolean = false,
    val tab: SpotifyLibraryTab = SpotifyLibraryTab.PLAYLISTS, val queue: SpotifyQueue? = null, val skipAccepted: Boolean = false,
    val nextOffset: Int? = null, val total: Int = 0, val rows: List<SpotifyPlaylist?> = emptyList(),
    val selectedPlaylist: SpotifyPlaylist? = null, val tracks: List<SpotifyTrackItem?> = emptyList(),
    val trackTotal: Int = 0, val nextTrackOffset: Int? = null, val loadingTracks: Boolean = false,
    val detailFailure: SpotifyFailure? = null, val currentTrackId: String? = null, val deviceName: String? = null,
    val contextLabel: String = "Playlist actual", val currentPlaylistId: String? = null, val canPlay: Boolean = false,
    val failure: SpotifyFailure? = null, val showAccountAction: Boolean = false,
    val showPreviousData: Boolean = false, val playAccepted: Boolean = false
) {
    override fun toString() = "SpotifyLibraryUiState(visible=$visible, loading=$loading, sending=$sending, failure=$failure)"
}
