package com.ruben.launcherruby.features.spotify.auth

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.spotify.data.SpotifyHttpClient
import com.ruben.launcherruby.features.spotify.data.SpotifyHttpResponse
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

internal interface SpotifyAccountGateway {
    suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials
    suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials
    suspend fun probe(accessToken: String): SpotifyPlaybackProbe
    suspend fun profile(accessToken: String): SpotifyUserProfile
}

internal class SpotifyTokenGateway(
    private val http: SpotifyHttpClient = SpotifyHttpClient(),
    private val nowEpochMs: () -> Long = System::currentTimeMillis
) : SpotifyAccountGateway {
    override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = withContext(DispatcherProvider.network) {
        val form = FormBody.Builder().add("client_id", SpotifyConfig.CLIENT_ID).add("grant_type", "authorization_code")
            .add("redirect_uri", SpotifyConfig.REDIRECT).add("code", callback.code).add("code_verifier", callback.verifier).build()
        parseCredentials(tokenRequest(form), nowEpochMs(), null)
    }
    override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = withContext(DispatcherProvider.network) {
        val form = FormBody.Builder().add("client_id", SpotifyConfig.CLIENT_ID).add("grant_type", "refresh_token")
            .add("refresh_token", previous.refreshToken).build()
        parseCredentials(tokenRequest(form), nowEpochMs(), previous)
    }
    override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = withContext(DispatcherProvider.network) {
        val response = http.execute(SpotifyHttpClient.bearerRequest(accessToken, "/me/player").build())
        if (response.status == 204) SpotifyPlaybackProbe(null, null, false, false)
        else parsePlayback(webApiBody(response))
    }
    override suspend fun profile(accessToken: String): SpotifyUserProfile = withContext(DispatcherProvider.network) {
        parseProfile(webApiBody(http.execute(SpotifyHttpClient.bearerRequest(accessToken, "/me").build())))
    }
    private suspend fun tokenRequest(body: FormBody) = tokenBody(http.execute(
        Request.Builder().url("https://accounts.spotify.com/api/token").post(body).build()))

    companion object {
        private fun webApiBody(response: SpotifyHttpResponse): String {
            if (response.status == 200 && response.body != null) return response.body
            throw SpotifyHttpClient.webApiFailure(response)
        }
        private fun tokenBody(response: SpotifyHttpResponse): String {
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
            val access = (json.opt("access_token") as? String ?: error("invalid token"))
                .also { require(it.length in 1..8192 && it.all { c -> c.code in 33..126 }) }
            val refresh = if (!json.isNull("refresh_token")) json.opt("refresh_token") as? String ?: error("invalid refresh") else previous?.refreshToken.orEmpty()
            require(refresh.length in 1..8192 && refresh.all { c -> c.code in 33..126 })
            require((json.opt("token_type") as? String).equals("Bearer", true))
            val rawExpiry = json.opt("expires_in") as? Number ?: error("invalid expiry")
            val expiry = rawExpiry.toLong().also { require(it in 1..86400 && rawExpiry.toDouble() == it.toDouble()) }
            val scopes = if (!json.isNull("scope")) (json.opt("scope") as? String ?: error("invalid scopes")).split(' ').filter(String::isNotBlank).toSet()
                else previous?.grantedScopes ?: emptySet()
            require(scopes.containsAll(if (previous == null) SpotifyConfig.SCOPES.split(' ') else SpotifyConfig.READ_SCOPE_SET))
            SpotifyCredentials(access, refresh, scopes, Math.addExact(nowMs, expiry * 1000))
        }
        fun parseProfile(body: String): SpotifyUserProfile = parseSafely {
            val json = JSONObject(body)
            val id = (json.opt("id") as? String)?.let(SpotifyHttpClient::cleanText)?.takeIf { it.isNotBlank() && it.length <= 200 } ?: error("invalid user")
            val name = (json.opt("display_name") as? String)?.let(SpotifyHttpClient::cleanText)?.takeIf(String::isNotBlank)?.take(200) ?: id
            val product = (json.opt("product") as? String)?.takeIf { it in setOf("premium", "free", "open") }
            val avatar = (json.optJSONArray("images")?.optJSONObject(0)?.opt("url") as? String)
                ?.takeIf { it.startsWith("https://") && it.length <= 2048 }
            SpotifyUserProfile(id, name, product, avatar)
        }
        fun parsePlayback(body: String): SpotifyPlaybackProbe = parseSafely {
            val json = JSONObject(body)
            val device = (json.optJSONObject("device")?.opt("name") as? String)
                ?.let(SpotifyHttpClient::cleanText)?.trim()?.takeIf(String::isNotBlank)?.take(200)
            val kind = (json.optJSONObject("context")?.opt("type") as? String)
                ?.takeIf { it in setOf("playlist", "album", "artist", "show") }
            SpotifyPlaybackProbe(device, kind, json.optBoolean("is_playing"), true)
        }
        private inline fun <T> parseSafely(action: () -> T): T = try { action() }
            catch (_: Exception) { throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE) }
    }
}
