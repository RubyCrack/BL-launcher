package com.ruben.launcherruby.core.updater

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import okio.source
import okio.buffer
import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class OtaCheckTest {
    private val release = OtaRelease(99, "3.9.0", "notes", "https://github.com/update.apk", 100, "a".repeat(64), false)

    @Test fun failedCheckKeepsThePausedReleaseAndProgress() {
        val paused = OtaState(OtaState.Phase.PAUSED, progress = 37, release = release)
        val failed = paused.checkFailed("GitHub respondió 503")
        assertEquals(OtaState.Phase.PAUSED, failed.phase)
        assertEquals(37, failed.progress)
        assertEquals(release, failed.release)
        assertEquals("GitHub respondió 503", failed.message)
    }

    @Test fun failedCheckPreservesRetryAndVerifiedInstallWhileEmptyStateStaysEmpty() {
        assertEquals(release, OtaState(OtaState.Phase.AVAILABLE, release = release).checkFailed("offline").release)
        val ready = OtaState(OtaState.Phase.READY, progress = 100, release = release).checkFailed("offline")
        assertEquals(OtaState.Phase.READY, ready.phase)
        assertEquals(100, ready.progress)
        assertEquals(release, ready.release)
        assertNull(OtaState().checkFailed("offline").release)
        assertEquals(OtaState.Phase.ERROR, OtaState().checkFailed("offline").phase)
    }

    @Test fun cancellationCancelsTheHttpCallAndIgnoresItsLateFailure() = runTest {
        val call = ControlledCall()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            OtaUpdater.fetchReleaseJson(call.request().url.toString(), 10, Call.Factory { call })
        }
        result.cancelAndJoin()
        assertTrue(call.isCanceled())
        call.callback.onFailure(call, IOException("late cancellation callback"))
        assertTrue(result.isCancelled)
    }

    @Test fun responseArrivingAfterCancellationStillClosesItsBody() = runTest {
        val call = ControlledCall()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            OtaUpdater.fetchReleaseJson(call.request().url.toString(), 10, Call.Factory { call })
        }
        result.cancelAndJoin()
        var closed = false
        val input = object : ByteArrayInputStream("ok".toByteArray()) {
            override fun close() { closed = true; super.close() }
        }
        val source = input.source().buffer()
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength() = 2L
            override fun source() = source
        }
        call.callback.onResponse(call, Response.Builder().request(call.request())
            .protocol(Protocol.HTTP_1_1).code(200).message("late").body(body).build())
        assertTrue(closed)
    }

    @Test fun responseLimitAndHttpFailureAreStillEnforced() = runTest {
        supervisorScope {
            for ((code, body) in listOf(200 to "too long", 503 to "")) {
                val call = ControlledCall()
                val result = async(start = CoroutineStart.UNDISPATCHED) {
                    OtaUpdater.fetchReleaseJson(call.request().url.toString(), 3, Call.Factory { call })
                }
                call.callback.onResponse(call, Response.Builder().request(call.request())
                    .protocol(Protocol.HTTP_1_1).code(code).message("controlled").body(body.toResponseBody()).build())
                val failure = runCatching { result.await() }.exceptionOrNull()
                assertTrue(if (code == 200) failure is IllegalArgumentException else failure is IllegalStateException)
            }
        }
    }

    private class ControlledCall : Call {
        lateinit var callback: Callback
        private var cancelled = false
        private var executed = false
        override fun request() = Request.Builder().url("https://example.invalid/catalog").build()
        override fun execute(): Response = error("Tests must not use blocking HTTP")
        override fun enqueue(responseCallback: Callback) { executed = true; callback = responseCallback }
        override fun cancel() { cancelled = true }
        override fun isCanceled() = cancelled
        override fun isExecuted() = executed
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = ControlledCall()
    }
}
