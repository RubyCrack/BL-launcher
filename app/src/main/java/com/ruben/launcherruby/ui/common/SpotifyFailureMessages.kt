package com.ruben.launcherruby.ui.common

import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure

/** Maps a Spotify failure to its localized user-facing message resource. */
internal fun SpotifyFailure.messageRes(queue: Boolean = false): Int = when (this) {
    SpotifyFailure.NETWORK -> R.string.spotify_error_network
    SpotifyFailure.INVALID_RESPONSE -> R.string.spotify_error_response
    SpotifyFailure.RECONNECT_REQUIRED -> R.string.spotify_error_reconnect
    SpotifyFailure.FORBIDDEN -> R.string.spotify_error_forbidden
    SpotifyFailure.RATE_LIMITED -> R.string.spotify_error_rate
    SpotifyFailure.PORT_IN_USE -> R.string.spotify_error_port
    SpotifyFailure.NO_BROWSER -> R.string.spotify_error_browser
    SpotifyFailure.STORAGE -> R.string.spotify_error_storage
    SpotifyFailure.EXPIRED -> R.string.spotify_error_expired
    SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED -> if (queue) R.string.spotify_queue_permission else R.string.spotify_play_permission
    SpotifyFailure.NOT_FOUND -> if (queue) R.string.spotify_queue_missing else R.string.spotify_playlist_missing
    SpotifyFailure.NO_ACTIVE_DEVICE -> R.string.spotify_no_active_device
}
