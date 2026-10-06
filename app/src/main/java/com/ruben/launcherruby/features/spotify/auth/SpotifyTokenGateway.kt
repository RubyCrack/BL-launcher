package com.ruben.launcherruby.features.spotify.auth

import com.ruben.launcherruby.features.spotify.data.SpotifyHttpClient
import com.ruben.launcherruby.features.spotify.data.SpotifyHttpResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

internal interface SpotifyAccountGateway {
    suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials
    suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials
    suspend fun probe(accessToken: String): SpotifyPlaybackProbe
}

internal class SpotifyTokenGateway(
    private val http: SpotifyHttpClient = SpotifyHttpClient(),
    private val nowEpochMs: () -> Long = System::currentTimeMillis
) : SpotifyAccountGateway {
    override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = withContext(Dispatchers.IO) {
        val form = FormBody.Builder().add("client_id", SpotifyConfig.CLIENT_ID).add("grant_type", "authorization_code")
            .add("redirect_uri", SpotifyConfig.REDIRECT).add("code", callback.code).add("code_verifier", callback.verifier).build()
        parseCredentials(tokenRequest(form), nowEpochMs(), null)
    }
    override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = withContext(Dispatchers.IO) {
        val form = FormBody.Builder().add("client_id", SpotifyConfig.CLIENT_ID).add("grant_type", "refresh_token")
            .add("refresh_token", previous.refreshToken).build()
        parseCredentials(tokenRequest(form), nowEpochMs(), previous)
    }
    override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = withContext(Dispatchers.IO) {
        val response = http.execute(Request.Builder().url("https://api.spotify.com/v1/me/player")
            .header("Authorization", "Bearer $accessToken").header("Accept", "application/json").build())
        if (response.status == 204) SpotifyPlaybackProbe(null, null, false, false)
        else parsePlayback(successBody(response))
    }
    private suspend fun tokenRequest(body: FormBody) = successBody(http.execute(
        Request.Builder().url("https://accounts.spotify.com/api/token").post(body).build()))

    companion object {
        private fun successBody(response: SpotifyHttpResponse): String {
            if (response.status == 200 && response.body != null) return response.body
            val failure = when (response.status) {
                400, 401 -> SpotifyFailure.RECONNECT_REQUIRED
                403 -> SpotifyFailure.FORBIDDEN
                429 -> SpotifyFailure.RATE_LIMITED
                else -> SpotifyFailure.NETWORK
            }
            throw SpotifyRequestException(failure, response.retryAfterSeconds)
        }
        fun parseCredentials(body: String, nowMs: Long, previous: SpotifyCredentials?): SpotifyCredentials = parseSafely {
            val json = JSONObject(body)
            val access = json.getString("access_token").also { require(it.length in 1..8192 && it.none(Char::isWhitespace)) }
            val refresh = if (json.has("refresh_token")) json.getString("refresh_token") else previous?.refreshToken.orEmpty()
            require(refresh.length in 1..8192 && refresh.none(Char::isWhitespace))
            require(json.optString("token_type").equals("Bearer", true))
            val expiry = json.getLong("expires_in").also { require(it in 1..86400) }
            val scopes = if (json.has("scope")) json.getString("scope").split(' ').filter(String::isNotBlank).toSet()
                else previous?.grantedScopes ?: emptySet()
            require(scopes.containsAll(SpotifyConfig.SCOPES.split(' ')))
            SpotifyCredentials(access, refresh, scopes, Math.addExact(nowMs, expiry * 1000))
        }
        fun parsePlayback(body: String): SpotifyPlaybackProbe = parseSafely {
            val json = JSONObject(body)
            val device = json.optJSONObject("device")?.optString("name")?.takeIf(String::isNotBlank)?.take(200)
            val kind = json.optJSONObject("context")?.optString("type")?.takeIf { it in setOf("playlist", "album", "artist", "show") }
            SpotifyPlaybackProbe(device, kind, json.optBoolean("is_playing"), true)
        }
        private inline fun <T> parseSafely(action: () -> T): T = try { action() }
            catch (_: Exception) { throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE) }
    }
}
