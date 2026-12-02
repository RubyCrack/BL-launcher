package com.ruben.launcherruby.features.spotify.data

import com.ruben.launcherruby.core.net.LauncherHttpClients
import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
import com.ruben.launcherruby.features.spotify.auth.SpotifyRequestException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okio.Buffer
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class SpotifyHttpResponse(val status: Int, val body: String?, val retryAfterSeconds: Long?) {
    override fun toString() = "SpotifyHttpResponse(status=$status, body=redacted)"
}

/** Individual calls follow the caller's lifetime; the reusable pool does not. */
internal class SpotifyHttpClient(private val callFactory: Call.Factory = CLIENT) {
    suspend fun execute(request: Request): SpotifyHttpResponse {
        require(request.url.scheme == "https" && request.url.port == 443 &&
            request.url.host in setOf("api.spotify.com", "accounts.spotify.com") &&
            request.url.username.isEmpty() && request.url.password.isEmpty())
        return suspendCancellableCoroutine { continuation ->
            val call = callFactory.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(SpotifyRequestException(SpotifyFailure.NETWORK))
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!continuation.isActive) return
                        try {
                            val retry = if (it.code == 429) it.header("Retry-After")?.toLongOrNull()?.takeIf { s -> s >= 0 }?.coerceIn(1L, 86400L) ?: 30L else null
                            val body = if (it.code == 204 || !it.isSuccessful) null else {
                                val source = it.body?.source() ?: throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
                                val buffer = Buffer()
                                while (continuation.isActive && buffer.size <= MAX_BODY_BYTES &&
                                    source.read(buffer, minOf(8192L, MAX_BODY_BYTES + 1 - buffer.size)) != -1L) { /* bounded read */ }
                                if (!continuation.isActive) return
                                if (buffer.size > MAX_BODY_BYTES) throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
                                buffer.readUtf8()
                            }
                            if (continuation.isActive) continuation.resume(SpotifyHttpResponse(it.code, body, retry))
                        } catch (failure: Throwable) {
                            val safe = failure as? SpotifyRequestException ?: SpotifyRequestException(SpotifyFailure.NETWORK)
                            if (continuation.isActive) continuation.resumeWithException(safe)
                        }
                    }
                }
            })
        }
    }
    companion object {
        private const val MAX_BODY_BYTES = 2_000_000L
        private val CONTROL_CHARS_REGEX = Regex("[\\p{Cntrl}]")
        internal val CLIENT = LauncherHttpClients.base.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

        fun bearerRequest(accessToken: String, path: String): Request.Builder =
            Request.Builder().url("https://api.spotify.com/v1$path")
                .header("Authorization", "Bearer $accessToken").header("Accept", "application/json")

        fun webApiFailure(response: SpotifyHttpResponse, playing: Boolean = false) = SpotifyRequestException(when (response.status) {
            401 -> SpotifyFailure.RECONNECT_REQUIRED
            403 -> SpotifyFailure.FORBIDDEN
            404 -> if (playing) SpotifyFailure.NO_ACTIVE_DEVICE else SpotifyFailure.NOT_FOUND
            429 -> SpotifyFailure.RATE_LIMITED
            else -> SpotifyFailure.NETWORK
        }, response.retryAfterSeconds)

        fun cleanText(value: String): String = value.take(300).replace(CONTROL_CHARS_REGEX, " ")
    }
}
