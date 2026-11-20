package com.ruben.launcherruby.features.spotify.auth

internal object SpotifyConfig {
    val CLIENT_ID: String
        get() = com.ruben.launcherruby.BuildConfig.SPOTIFY_CLIENT_ID
    const val RETURN_DELAY_MS = 5_000L
    const val REDIRECT = "http://127.0.0.1:8888/callback"
    const val READ_SCOPES = "user-read-currently-playing user-read-playback-state playlist-read-private"
    const val PLAYBACK_SCOPE = "user-modify-playback-state"
    const val PROFILE_SCOPE = "user-read-private"
    const val SCOPES = "$READ_SCOPES $PLAYBACK_SCOPE $PROFILE_SCOPE"
    val READ_SCOPE_SET: Set<String> = READ_SCOPES.split(' ').toSet()
    fun requireProfile(profileId: String) {
        require(com.ruben.launcherruby.core.prefs.ProfilePrefsManager.PROFILES.contains(profileId))
    }
}

internal class SpotifyCredentials(
    val accessToken: String, val refreshToken: String,
    val grantedScopes: Set<String>, val expiresAtEpochMs: Long
) {
    override fun toString() = "SpotifyCredentials(redacted)"
}

internal class SpotifyAuthorizationRequest(val profileId: String, val authorizationUrl: String, val generation: Long) {
    override fun toString() = "SpotifyAuthorizationRequest(redacted)"
}

internal sealed interface SpotifyCallbackResult {
    class Accepted(val code: String, val verifier: String, val profileId: String, val generation: Long) : SpotifyCallbackResult {
        override fun toString() = "Accepted(redacted)"
    }
    data object Denied : SpotifyCallbackResult
    data object Invalid : SpotifyCallbackResult
    data object Expired : SpotifyCallbackResult
}

internal enum class SpotifyFailure {
    NETWORK, INVALID_RESPONSE, RECONNECT_REQUIRED, FORBIDDEN, RATE_LIMITED,
    PORT_IN_USE, NO_BROWSER, STORAGE, EXPIRED, PLAYBACK_PERMISSION_REQUIRED, NOT_FOUND, NO_ACTIVE_DEVICE
}
internal open class SpotifyRequestException(val failure: SpotifyFailure, val retryAfterSeconds: Long? = null) :
    Exception(failure.name)

internal data class SpotifyUserProfile(val id: String, val displayName: String, val product: String?, val avatarUrl: String?) {
    override fun toString() = "SpotifyUserProfile(redacted)"
}

internal data class SpotifyPlaybackProbe(val deviceName: String?, val contextType: String?, val isPlaying: Boolean, val available: Boolean)

internal sealed interface SpotifyConnectionState {
    data object LoadingLocal : SpotifyConnectionState
    data object Disconnected : SpotifyConnectionState
    class AwaitingConsent(val request: SpotifyAuthorizationRequest) : SpotifyConnectionState
    data object Authorizing : SpotifyConnectionState
    data class Connected(val user: SpotifyUserProfile? = null) : SpotifyConnectionState
    data object Checking : SpotifyConnectionState
    data class Checked(val probe: SpotifyPlaybackProbe, val user: SpotifyUserProfile? = null) : SpotifyConnectionState
    data class Failed(val reason: SpotifyFailure) : SpotifyConnectionState
}
