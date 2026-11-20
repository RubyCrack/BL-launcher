package com.ruben.launcherruby.features.spotify.data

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
                            val retry = if (it.code == 429) it.header("Retry-After")?.toLongOrNull()?.takeIf { s -> s in 1..86400 } ?: 30L else null
                            val body = if (it.code == 204 || !it.isSuccessful) null else {
                                val source = it.body?.source() ?: throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
                                val buffer = Buffer()
                                while (buffer.size <= MAX_BODY_BYTES && source.read(buffer, minOf(8192L, MAX_BODY_BYTES + 1 - buffer.size)) != -1L) { /* bounded read */ }
                                if (buffer.size > MAX_BODY_BYTES) throw SpotifyRequestException(SpotifyFailure.INVALID_RESPONSE)
                                buffer.readUtf8()
                            }
                            if (continuation.isActive) continuation.resume(SpotifyHttpResponse(it.code, body, retry))
                        } catch (failure: Exception) {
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
        internal val CLIENT = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
    }
}
