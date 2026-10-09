package com.ruben.launcherruby.features.spotify.auth

internal class SpotifyCredentialCorruptionException : SpotifyRequestException(SpotifyFailure.STORAGE)

internal interface SpotifyCredentialStore {
    suspend fun read(profileId: String): SpotifyCredentials?
    suspend fun write(profileId: String, credentials: SpotifyCredentials)
    suspend fun clear(profileId: String)
}
