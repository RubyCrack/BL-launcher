package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
import com.ruben.launcherruby.features.spotify.data.SpotifyPlaylist

internal data class SpotifyLibraryUiState(
    val visible: Boolean = false, val loading: Boolean = false, val sending: Boolean = false,
    val nextOffset: Int? = null, val total: Int = 0, val rows: List<SpotifyPlaylist?> = emptyList(),
    val contextLabel: String = "Playlist actual", val currentPlaylistId: String? = null, val canPlay: Boolean = false,
    val failure: SpotifyFailure? = null, val showAccountAction: Boolean = false,
    val showPreviousData: Boolean = false, val selectionAccepted: Boolean = false
) {
    override fun toString() = "SpotifyLibraryUiState(visible=$visible, loading=$loading, sending=$sending, failure=$failure)"
}
