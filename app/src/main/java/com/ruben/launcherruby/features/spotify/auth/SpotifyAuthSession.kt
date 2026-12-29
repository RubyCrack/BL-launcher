package com.ruben.launcherruby.features.spotify.auth

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal enum class SpotifyCallbackRejection(val message: String) {
    NO_PENDING_SESSION("No hay una conexión pendiente. Inicia otra desde Ajustes."),
    CALLBACK_ADDRESS("La dirección de retorno no coincide."),
    REQUEST_TOO_LARGE("El retorno supera el tamaño permitido."),
    PARAMETERS("Los parámetros de autorización no son válidos."),
    STATE_MISMATCH("El retorno pertenece a otra solicitud de conexión.")
}

/** Pure, one-shot PKCE transaction. No credentials are logged or persisted here. */
internal class SpotifyAuthSession(
    private val clientId: String = SpotifyConfig.CLIENT_ID,
    private val nowElapsedMs: () -> Long,
    private val random: SecureRandom = SecureRandom()
) {
    private class Pending(val request: SpotifyAuthorizationRequest, val state: String, val verifier: String, val createdAt: Long)
    private var pending: Pending? = null
    @Volatile var lastRejection: SpotifyCallbackRejection? = null
        private set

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
        lastRejection = null
        val transaction = pending ?: return reject(SpotifyCallbackRejection.NO_PENDING_SESSION)
        if (nowElapsedMs() - transaction.createdAt !in 0 until 300_000L) {
            pending = null
            return SpotifyCallbackResult.Expired
        }
        if (host != "127.0.0.1:8888") return reject(SpotifyCallbackRejection.CALLBACK_ADDRESS)
        if (requestTarget.length > 4096) return reject(SpotifyCallbackRejection.REQUEST_TOO_LARGE)
        val params = try {
            val uri = URI(requestTarget)
            if (uri.isAbsolute || uri.rawAuthority != null || uri.path != "/callback" || uri.rawFragment != null) return reject(SpotifyCallbackRejection.CALLBACK_ADDRESS)
            val pairs = (uri.rawQuery ?: return reject(SpotifyCallbackRejection.PARAMETERS)).split('&').map { pair ->
                val parts = pair.split('=', limit = 2)
                if (parts.size != 2) return reject(SpotifyCallbackRejection.PARAMETERS)
                URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
            }
            if (pairs.any { it.first.isEmpty() } || pairs.map { it.first }.distinct().size != pairs.size) {
                return reject(SpotifyCallbackRejection.PARAMETERS)
            }
            // RFC 6749 §4.1.2: ignore response extensions, retaining unique required fields.
            // Code size is bounded by the whole request, not an assumed provider-specific limit.
            pairs.filter { it.first in RESPONSE_FIELDS }.toMap().also { fields ->
                if (fields["state"] == null || fields.containsKey("code") == fields.containsKey("error") ||
                    fields.values.any { value -> value.isEmpty() || value.any { it.code !in 32..126 } }) {
                    return reject(SpotifyCallbackRejection.PARAMETERS)
                }
            }
        } catch (_: Exception) { return reject(SpotifyCallbackRejection.PARAMETERS) }
        val state = params.getValue("state")
        if (!MessageDigest.isEqual(state.toByteArray(StandardCharsets.US_ASCII), transaction.state.toByteArray(StandardCharsets.US_ASCII))) return reject(SpotifyCallbackRejection.STATE_MISMATCH)
        pending = null
        return if (params.containsKey("error")) SpotifyCallbackResult.Denied
        else SpotifyCallbackResult.Accepted(params.getValue("code"), transaction.verifier, transaction.request.profileId, transaction.request.generation)
    }

    @Synchronized fun isExpired(): Boolean {
        val transaction = pending ?: return true
        return nowElapsedMs() - transaction.createdAt !in 0 until 300_000L
    }

    @Synchronized fun cancel() { pending = null }
    private fun reject(reason: SpotifyCallbackRejection): SpotifyCallbackResult {
        lastRejection = reason
        return SpotifyCallbackResult.Invalid
    }
    private fun randomString(size: Int) = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(size).also(random::nextBytes))

    companion object {
        private val RESPONSE_FIELDS = setOf("state", "code", "error")
        fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
    }
}
