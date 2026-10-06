package com.ruben.launcherruby.features.spotify.auth

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Pure, one-shot PKCE transaction. No credentials are logged or persisted here. */
internal class SpotifyAuthSession(
    private val clientId: String = SpotifyConfig.CLIENT_ID,
    private val nowElapsedMs: () -> Long,
    private val random: SecureRandom = SecureRandom()
) {
    private class Pending(val request: SpotifyAuthorizationRequest, val state: String, val verifier: String, val createdAt: Long)
    private var pending: Pending? = null

    @Synchronized fun prepare(profileId: String, generation: Long): SpotifyAuthorizationRequest {
        SpotifyConfig.requireProfile(profileId)
        val verifier = randomString(64)
        val state = randomString(32)
        val params = linkedMapOf("client_id" to clientId, "response_type" to "code",
            "redirect_uri" to SpotifyConfig.REDIRECT, "scope" to SpotifyConfig.SCOPES,
            "state" to state, "code_challenge_method" to "S256", "code_challenge" to challenge(verifier),
            "show_dialog" to "true")
        val query = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        return SpotifyAuthorizationRequest(profileId, "https://accounts.spotify.com/authorize?$query", generation).also {
            pending = Pending(it, state, verifier, nowElapsedMs())
        }
    }

    @Synchronized fun consume(host: String, requestTarget: String): SpotifyCallbackResult {
        val transaction = pending ?: return SpotifyCallbackResult.Invalid
        if (nowElapsedMs() - transaction.createdAt !in 0 until 300_000L) {
            pending = null
            return SpotifyCallbackResult.Expired
        }
        if (host != "127.0.0.1:8888" || requestTarget.length > 4096) return SpotifyCallbackResult.Invalid
        val params = try {
            val uri = URI(requestTarget)
            if (uri.isAbsolute || uri.rawAuthority != null || uri.path != "/callback" || uri.rawFragment != null) return SpotifyCallbackResult.Invalid
            val pairs = (uri.rawQuery ?: return SpotifyCallbackResult.Invalid).split('&').map { pair ->
                val parts = pair.split('=', limit = 2)
                if (parts.size != 2) return SpotifyCallbackResult.Invalid
                URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
            }
            if (pairs.size != 2 || pairs.map { it.first }.distinct().size != 2 ||
                pairs.any { (key, value) -> key !in setOf("state", "code", "error") ||
                    value.isEmpty() || value.length > 2048 || value.any { it.code !in 32..126 } }) return SpotifyCallbackResult.Invalid
            pairs.toMap()
        } catch (_: Exception) { return SpotifyCallbackResult.Invalid }
        val state = params["state"] ?: return SpotifyCallbackResult.Invalid
        if (!MessageDigest.isEqual(state.toByteArray(StandardCharsets.US_ASCII), transaction.state.toByteArray(StandardCharsets.US_ASCII))) return SpotifyCallbackResult.Invalid
        pending = null
        return if (params.containsKey("error")) SpotifyCallbackResult.Denied
        else SpotifyCallbackResult.Accepted(params.getValue("code"), transaction.verifier, transaction.request.profileId, transaction.request.generation)
    }

    @Synchronized fun cancel() { pending = null }
    private fun randomString(size: Int) = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(size).also(random::nextBytes))

    companion object {
        fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
    }
}
