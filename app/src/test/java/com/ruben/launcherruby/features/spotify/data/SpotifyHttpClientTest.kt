package com.ruben.launcherruby.features.spotify.data

import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
import com.ruben.launcherruby.features.spotify.auth.SpotifyRequestException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyHttpClientTest {
    private class FakeCall(val response: Response? = null) : Call {
        var cancelled = false
        var callback: Callback? = null
        override fun request() = Request.Builder().url("https://api.spotify.com/v1/me/player").build()
        override fun execute(): Response = error("sync forbidden")
        override fun enqueue(responseCallback: Callback) { callback = responseCallback; response?.let { responseCallback.onResponse(this, it) } }
        override fun cancel() { cancelled = true }
        override fun isExecuted() = callback != null
        override fun isCanceled() = cancelled
        override fun timeout() = Timeout()
        override fun clone(): Call = FakeCall(response)
    }
    private fun response(code: Int, body: String, retry: String? = null) = Response.Builder()
        .request(Request.Builder().url("https://api.spotify.com/v1/me/player").build())
        .protocol(Protocol.HTTP_1_1).code(code).message("test").body(body.toResponseBody())
        .apply { retry?.let { header("Retry-After", it) } }.build()

    @Test fun cancellationCancelsActualCall() = runTest {
        val call = FakeCall()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            SpotifyHttpClient(Call.Factory { call }).execute(call.request())
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(call.cancelled)
    }
    @Test fun noContentAndRetryAfterArePreserved() = runTest {
        for (code in listOf(204, 401, 403, 429)) {
            val call = FakeCall(response(code, "", "invalid"))
            val result = SpotifyHttpClient(Call.Factory { call }).execute(call.request())
            assertEquals(code, result.status)
            if (code == 204) assertNull(result.body)
            if (code == 429) assertEquals(30L, result.retryAfterSeconds)
        }
        val zeroRetry = FakeCall(response(429, "", "0"))
        assertEquals(1L, SpotifyHttpClient(Call.Factory { zeroRetry }).execute(zeroRetry.request()).retryAfterSeconds)
    }
    @Test fun oversizedBodyFailsWithoutPublishingContent() = runTest {
        val call = FakeCall(response(200, "x".repeat(2_000_001)))
        try {
            SpotifyHttpClient(Call.Factory { call }).execute(call.request())
            fail("oversized response accepted")
        } catch (failure: SpotifyRequestException) { assertEquals(SpotifyFailure.INVALID_RESPONSE, failure.failure) }
    }
    @Test fun unexpectedDestinationIsRejectedBeforeBearerRequest() = runTest {
        var calls = 0
        try {
            SpotifyHttpClient(Call.Factory { calls++; error("must not dispatch") })
                .execute(Request.Builder().url("https://example.com/").build())
            fail("untrusted host accepted")
        } catch (_: IllegalArgumentException) { assertEquals(0, calls) }
    }
}
