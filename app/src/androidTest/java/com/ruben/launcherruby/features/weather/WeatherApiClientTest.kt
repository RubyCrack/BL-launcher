package com.ruben.launcherruby.features.weather

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.Locale

/** Real Android JsonReader and coroutine bridge, with controlled HTTP callbacks and no network. */
@RunWith(AndroidJUnit4::class)
class WeatherApiClientTest {
    @Test fun rejectsInvalidCoordinatesBeforeCreatingHttpCall() = runBlocking {
        var calls = 0
        val client = WeatherApiClient(Call.Factory { calls++; error("Invalid coordinates reached HTTP") })
        for ((latitude, longitude) in listOf(Double.NaN to 0.0, 91.0 to 0.0, 0.0 to Double.NEGATIVE_INFINITY, 0.0 to 181.0)) {
            assertTrue(runCatching { client.fetch(latitude, longitude) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(0, calls)
    }

    @Test fun sharedClientHasATotalDeadlineAsWellAsReadAndConnectTimeouts() {
        val client = WeatherApiClient::class.java.getDeclaredField("HTTP_CLIENT")
            .apply { isAccessible = true }.get(null) as OkHttpClient
        assertEquals(20_000, client.callTimeoutMillis)
        assertEquals(10_000, client.readTimeoutMillis)
        assertEquals(10_000, client.connectTimeoutMillis)
    }
    @Test
    fun requestUsesUsCoordinatesAndSuccessRoundsTemperatureAndClosesBody() = runBlocking {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val factory = ControlledCalls()
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                WeatherApiClient(factory).fetch(40.4167754, -3.7037904)
            }
            assertEquals(
                "https://api.open-meteo.com/v1/forecast?latitude=40.416775&longitude=-3.703790&current_weather=true",
                factory.call.request().url.toString()
            )
            assertEquals("GET", factory.call.request().method)
            val body = TrackingBody("""{"latitude":40,"ignored":{"nested":[1,2]},"current_weather":{"windspeed":3,"temperature":20.7,"weathercode":3}}""")
            factory.call.respond(200, body)
            assertEquals(WeatherReading(21, 3), pending.await().getOrThrow())
            assertTrue(body.closed)
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun negativeAndZeroTemperaturesRemainValidAndMissingWeatherCodeDefaultsToUnknown() = runBlocking {
        listOf(-3.6 to -4, 0.0 to 0).forEach { (raw, expected) ->
            val factory = ControlledCalls()
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                WeatherApiClient(factory).fetch(0.0, 0.0)
            }
            val body = TrackingBody("""{"current_weather":{"temperature":$raw}}""")
            factory.call.respond(200, body)
            assertEquals(WeatherReading(expected, -1), pending.await().getOrThrow())
            assertTrue(body.closed)
        }
    }

    @Test
    fun missingMalformedAndNullTemperatureNeverBecomeZeroReadings() = runBlocking {
        listOf(
            "{}", "{broken", """{"current_weather":{}}""",
            """{"current_weather":{"weathercode":3}}""",
            """{"current_weather":{"temperature":null}}""",
            """{"current_weather":{"temperature":"invalid"}}"""
        ).forEach { payload ->
            val factory = ControlledCalls()
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                WeatherApiClient(factory).fetch(0.0, 0.0)
            }
            val body = TrackingBody(payload)
            factory.call.respond(200, body)
            assertEquals(payload, WeatherFetchResult.Failure(WeatherFetchFailure.INVALID_PAYLOAD), pending.await())
            assertTrue(payload, body.closed)
        }
    }

    @Test
    fun httpFailureKeepsItsReasonAndClosesBodyWithoutParsing() = runBlocking {
        val factory = ControlledCalls()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            WeatherApiClient(factory).fetch(0.0, 0.0)
        }
        val body = TrackingBody("{broken")
        factory.call.respond(503, body)
        assertEquals(WeatherFetchResult.Failure(WeatherFetchFailure.HTTP_ERROR), pending.await())
        assertTrue(body.closed)
        assertEquals(0L, body.readBytes)
    }

    @Test
    fun networkFailurePropagatesOriginalIOException() = runBlocking {
        val factory = ControlledCalls()
        // Catch inside async so the expected exception does not cancel the test's parent scope.
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { WeatherApiClient(factory).fetch(0.0, 0.0) }
        }
        val failure = IOException("controlled offline failure")
        factory.call.fail(failure)
        assertSame(failure, pending.await().exceptionOrNull())
    }

    @Test
    fun cancellationCancelsHttpAndLateResponseIsClosedWithoutRevivingRequest() = runBlocking {
        val factory = ControlledCalls()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            WeatherApiClient(factory).fetch(0.0, 0.0)
        }
        pending.cancel()
        pending.join()
        assertTrue(factory.call.isCanceled())
        val body = TrackingBody("""{"current_weather":{"temperature":21}}""")
        factory.call.respond(200, body)
        assertTrue(body.closed)
        assertTrue(pending.isCancelled)
    }

    @Test
    fun canceledHttpFailureIsIgnoredAndSubsequentRequestIsIndependent() = runBlocking {
        val factory = ControlledCalls()
        val client = WeatherApiClient(factory)
        val first = async(start = CoroutineStart.UNDISPATCHED) { client.fetch(0.0, 0.0) }
        val firstCall = factory.call
        first.cancel()
        first.join()
        firstCall.fail(IOException("Canceled"))

        val next = async(start = CoroutineStart.UNDISPATCHED) { client.fetch(1.0, 2.0) }
        assertNotSame(firstCall, factory.call)
        assertFalse(factory.call.isCanceled())
        factory.call.respond(200, TrackingBody("""{"current_weather":{"temperature":26}}"""))
        assertEquals(WeatherReading(26, -1), next.await().getOrThrow())
        assertTrue(first.isCancelled)
    }

    private class ControlledCalls : Call.Factory {
        lateinit var call: ControlledCall
        override fun newCall(request: Request): Call = ControlledCall(request).also { call = it }
    }

    private class ControlledCall(private val request: Request) : Call {
        private lateinit var callback: Callback
        private var executed = false
        private var canceled = false
        override fun request() = request
        override fun enqueue(responseCallback: Callback) {
            check(!executed)
            executed = true
            callback = responseCallback
        }
        override fun execute(): Response = error("Must use async HTTP")
        override fun cancel() { canceled = true }
        override fun isExecuted() = executed
        override fun isCanceled() = canceled
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = ControlledCall(request)
        fun fail(error: IOException) = callback.onFailure(this, error)
        fun respond(code: Int, body: ResponseBody) = callback.onResponse(this,
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("controlled response").body(body).build())
    }

    private class TrackingBody(payload: String) : ResponseBody() {
        var closed = false
        var readBytes = 0L
        private val content = Buffer().writeUtf8(payload)
        private val length = content.size
        private val tracked = object : ForwardingSource(content) {
            override fun close() { closed = true; super.close() }
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also {
                if (it > 0L) readBytes += it
            }
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength() = length
        override fun source(): BufferedSource = tracked
    }
}
