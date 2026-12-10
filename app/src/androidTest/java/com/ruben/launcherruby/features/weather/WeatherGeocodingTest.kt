package com.ruben.launcherruby.features.weather

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WeatherGeocodingTest {
    private val gps = WeatherLocationPolicy.Coordinates(40.0, -3.0)
    private val gpsRevision = MutableStateFlow(0L)

    @Test fun workingAndroidBackendAvoidsWebAndUnavailableBackendUsesCurrentGps() = runBlocking {
        var webCalls = 0
        val working = AndroidWeatherGeocoder({ _, _ -> " Madrid " }, { _, _ -> webCalls++; "Web" }, { gps },
            gpsRevision = gpsRevision)
        assertEquals("Madrid", working.resolve(40.0, -3.0)?.name)
        assertEquals(0, webCalls)
        val absent = AndroidWeatherGeocoder({ _, _ -> null }, { lat, lon ->
            assertEquals(gps.latitude, lat, 0.0); assertEquals(gps.longitude, lon, 0.0)
            webCalls++; "Madrid"
        }, { gps }, gpsRevision = gpsRevision)
        assertEquals("Madrid", absent.resolve(40.0, -3.0)?.name)
        assertEquals(1, webCalls)
    }

    @Test fun platformErrorCanFallbackButPreferencesAndUnrelatedGpsCannot() = runBlocking {
        var webCalls = 0
        suspend fun resolve(current: WeatherLocationPolicy.Coordinates?) = AndroidWeatherGeocoder(
            { _, _ -> throw IOException("no geocoder service") }, { _, _ -> webCalls++; "City" }, { current },
            gpsRevision = gpsRevision
        ).resolve(40.0, -3.0)?.name
        assertNull(resolve(null))
        assertNull(resolve(WeatherLocationPolicy.Coordinates(41.0, 2.0)))
        assertEquals("City", resolve(gps))
        assertEquals(1, webCalls)
    }

    @Test fun platformTimeoutStillReachesTheWebFallback() = runBlocking {
        val started = System.nanoTime()
        val resolver = AndroidWeatherGeocoder({ _, _ -> Thread.sleep(10_000L); "late" }, { _, _ -> "Web" }, { gps },
            gpsRevision = gpsRevision)
        assertEquals("Web", withTimeout(5_000L) { resolver.resolve(40.0, -3.0)?.name })
        assertTrue((System.nanoTime() - started) / 1_000_000L < 4_500L)
    }

    @Test fun releasingCallerCancelsPlatformWaitWithoutStartingWeb() = runBlocking {
        val entered = CountDownLatch(1)
        var webCalls = 0
        val resolver = AndroidWeatherGeocoder({ _, _ -> entered.countDown(); Thread.sleep(10_000L); "late" },
            { _, _ -> webCalls++; "Web" }, { gps }, gpsRevision = gpsRevision)
        val job = async(Dispatchers.Default) { resolver.resolve(40.0, -3.0) }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(0, webCalls)
    }

    @Test fun webParsesCityOrLocalityAndInvalidPayloadOrHttpErrorsRemainAbsent() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("api.bigdatacloud.net", chain.request().url.host)
            assertEquals("40.0", chain.request().url.queryParameter("latitude"))
            assertEquals("-3.0", chain.request().url.queryParameter("longitude"))
            assertEquals("BlackBirdLauncher/Android", chain.request().header("User-Agent"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("test").body("""{"city":"","localityName":"Parada de Rubiales"}""".toResponseBody()).build()
        }.build()
        try { assertEquals("Parada de Rubiales", WeatherWebGeocoder(client).resolve(40.0, -3.0)) }
        finally { client.dispatcher.executorService.shutdownNow(); client.connectionPool.evictAll() }
        for ((code, payload, expected) in listOf(
            Triple(200, """{"city":"Madrid","localityName":"Centro"}""", "Madrid"),
            Triple(200, """{"city":null,"localityName":"Parada"}""", "Parada"),
            Triple(200, """{"city":false,"localityName":123}""", null),
            Triple(200, "{broken", null), Triple(200, "{}", null), Triple(503, """{"city":"Wrong"}""", null))) {
            val factory = ControlledCalls()
            val pending = async(start = CoroutineStart.UNDISPATCHED) { WeatherWebGeocoder(factory).resolve(40.0, -3.0) }
            factory.respond(code, payload)
            assertEquals(expected, pending.await())
        }
    }

    @Test fun webCancellationCancelsHttpAndIgnoresLateResults() = runBlocking {
        val factory = ControlledCalls()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { WeatherWebGeocoder(factory).resolve(40.0, -3.0) }
        pending.cancelAndJoin()
        assertTrue(factory.canceled)
        factory.respond(200, """{"city":"late"}""")
        assertTrue(pending.isCancelled)
    }

    private class ControlledCalls : Call.Factory {
        private lateinit var request: Request
        private lateinit var callback: Callback
        var canceled = false
        private val call = object : Call {
            override fun request() = request
            override fun enqueue(responseCallback: Callback) { callback = responseCallback }
            override fun execute(): Response = error("Async only")
            override fun cancel() { canceled = true }
            override fun isCanceled() = canceled
            override fun isExecuted() = true
            override fun timeout() = okio.Timeout.NONE
            override fun clone(): Call = error("Unused")
        }
        override fun newCall(request: Request): Call { this.request = request; return call }
        fun respond(code: Int, payload: String) = callback.onResponse(call,
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(payload.toResponseBody()).build())
    }
}
