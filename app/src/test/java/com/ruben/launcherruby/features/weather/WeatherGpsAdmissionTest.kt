package com.ruben.launcherruby.features.weather

import android.app.Application
import android.location.Location
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.*
import okhttp3.Call
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WeatherGpsAdmissionTest {
    @Test fun offlineBurstChecksNetworkOnceAndNextFixRetriesWithLatestCoordinates() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            f.online = false
            repeat(50) { f.manager.actualizarPosicionGps(fix(40.0 + it * 0.01, ++f.elapsed)) }
            runCurrent()
            assertTrue(f.requests.isEmpty())
            assertEquals(1, f.networkChecks)
            f.online = true
            f.manager.actualizarPosicionGps(fix(42.0, ++f.elapsed))
            runCurrent()
            assertEquals("42.000000", f.requests.single().url.queryParameter("latitude"))
        } finally { f.manager.liberar() }
    }

    @Test fun corruptExpiredFutureAndRetiredFixesCannotReplaceCurrentLocation() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            for ((lat, sampled) in listOf(Double.NaN to 100_000L, 40.0 to 0L,
                40.0 to 39_999L, 40.0 to 100_001L)) f.manager.actualizarPosicionGps(fix(lat, sampled))
            runCurrent()
            assertTrue(f.requests.isEmpty())
            f.manager.actualizarPosicionGps(fix(40.0, 100_000L))
            runCurrent()
            assertEquals(1, f.requests.size)
            f.manager.actualizarPosicionGps(fix(42.0, 99_999L))
            f.manager.pedirConPrefs(true)
            runCurrent()
            assertEquals("40.000000", f.requests.last().url.queryParameter("latitude"))
        } finally { f.manager.liberar() }
    }

    @Test fun tunnelKeepsLastKnownAreaAndExpiredReadingBecomesStale() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(42.0, 100_000L))
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)
            f.elapsed += 3_600_001L
            f.now += 3_600_001L
            f.failure = IOException("tunnel")
            f.manager.pedirConPrefs(true)
            runCurrent()
            assertEquals("42.000000", f.requests.last().url.queryParameter("latitude"))
            assertEquals(20, f.manager.state.value.tempCelsius)
            assertTrue(f.manager.state.value.stale)
            f.failure = java.net.SocketTimeoutException("timeout")
            f.manager.pedirConPrefs(true)
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)
            assertTrue(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun aBurstInTheSameAreaKeepsOneHttpRequest() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            repeat(50) { f.manager.actualizarPosicionGps(fix(40.0, 99_950L + it)) }
            assertEquals(0, f.networkChecks)
            runCurrent()
            assertEquals(1, f.requests.size)
            verify(exactly = 0) { f.calls.single().cancel() }
        } finally { f.manager.liberar() }
    }

    @Test fun disablingGpsBeforeAQueuedRequestUsesOnlyConfiguredCoordinates() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(42.0, 100_000L))
            f.disableGps()
            runCurrent()
            assertTrue(f.requests.isEmpty())

            f.manager.pedirConPrefs(true)
            runCurrent()
            assertEquals("40.000000", f.requests.single().url.queryParameter("latitude"))
        } finally { f.manager.liberar() }
    }

    @Test fun disablingGpsCancelsAnInFlightGpsRequestFromTheSettingsChange() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
            runCurrent()
            val call = f.calls.single()
            f.disableGps()
            runCurrent()
            verify(exactly = 1) { call.cancel() }
            f.enableGps()
            f.callbacks.first().onResponse(call, Response.Builder().request(f.requests.first())
                .protocol(Protocol.HTTP_1_1).code(200).message("late")
                .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build())
            runCurrent()
            assertNull(f.manager.state.value.tempCelsius)
        } finally { f.manager.liberar() }
    }

    @Test fun disablingGpsAllowsConfiguredWeatherAtTheSameCoordinates() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            val gpsCall = f.calls.single()

            f.hold = false
            f.disableGps()
            runCurrent()

            verify(exactly = 1) { gpsCall.cancel() }
            assertEquals(2, f.requests.size)
            assertEquals("40.000000", f.requests.last().url.queryParameter("latitude"))
            assertEquals(20, f.manager.state.value.tempCelsius)

            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(2, f.requests.size)
        } finally { f.manager.liberar() }
    }

    @Test fun optingBackInDiscardsTheQueuedConfiguredFallback() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            f.disableGps()
            f.enableGps()
            runCurrent()
            assertEquals(1, f.requests.size)

            f.hold = false
            f.elapsed++
            f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
            runCurrent()
            assertEquals(2, f.requests.size)
            assertEquals("42.000000", f.requests.last().url.queryParameter("latitude"))
        } finally { f.manager.liberar() }
    }

    @Test fun disablingGpsWhileReplacingAnAlreadyCanceledCallUsesConfiguredCoordinates() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            val old = f.calls.single()

            f.hold = false
            f.onNetworkCheck = f::disableGps
            f.elapsed++
            f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
            runCurrent()

            verify(exactly = 1) { old.cancel() }
            assertEquals(2, f.requests.size)
            assertEquals("40.000000", f.requests.last().url.queryParameter("latitude"))
            assertEquals(20, f.manager.state.value.tempCelsius)
        } finally { f.manager.liberar() }
    }

    @Test fun disablingGpsWhileOnlyTheCityIsPendingKeepsThePublishedReading() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler)) { _, _ -> awaitCancellation() }
        try {
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            f.disableGps()
            runCurrent()
            assertEquals(1, f.requests.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
        } finally { f.manager.liberar() }
    }

    @Test fun configuredReadingRejectsGpsCityWhenConsentChangesBeforePublication() = runTest {
        lateinit var f: Fixture
        f = Fixture(StandardTestDispatcher(testScheduler), StandardTestDispatcher(testScheduler)) { _, _ ->
            // This runs ahead of the city publication on the separate main dispatcher.
            launch {
                f.disableGps()
                f.enableGps()
            }
            WeatherCityResolver.City("Madrid", gpsRevision = 0L)
        }
        try {
            f.hold = true
            f.manager.pedirConPrefs()
            runCurrent()
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            val call = f.calls.single()
            f.callbacks.single().onResponse(call, Response.Builder().request(f.requests.single())
                .protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build())
            runCurrent()

            verify(exactly = 0) { call.cancel() }
            assertEquals(20, f.manager.state.value.tempCelsius)
            assertEquals("--", f.manager.state.value.cityName)
            assertEquals("--", f.cacheStore.load()?.cityName)
            assertNull(f.cityResolver.cachedCity(40.0, -3.0))
        } finally { f.manager.liberar() }
    }

    @Test fun locationReplacementCancelsOldCallAndReleaseRejectsLateCallbacks() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.pedir(40.0, -3.0, true)
            runCurrent()
            val old = f.calls.single()
            f.manager.pedir(42.0, -3.0, true)
            runCurrent()
            verify(exactly = 1) { old.cancel() }
            val active = f.calls.last()
            f.manager.liberar()
            runCurrent()
            verify(exactly = 1) { active.cancel() }
            f.callbacks.forEachIndexed { index, callback -> callback.onFailure(f.calls[index], IOException("late")) }
            runCurrent()
            assertNull(f.manager.state.value.tempCelsius)
        } finally { f.manager.liberar() }
    }

    @Test fun coldBootConfiguredAttemptFollowedByFirstGpsFixIsNotThrottledForFiveMinutes() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(1, f.requests.size)

            f.elapsed += 2_000L
            f.manager.actualizarPosicionGps(fix(41.3874, f.elapsed))
            runCurrent()
            assertEquals(2, f.requests.size)
        } finally { f.manager.liberar() }
    }

    @Test fun movedGpsMarksLiveReadingStaleEvenWhenGpsThrottleActive() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            assertEquals(1, f.requests.size)
            assertFalse(f.manager.state.value.stale)

            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            assertEquals(1, f.requests.size)
            assertTrue(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun movedGpsCancelsUnfinishedRequestBeforeThrottle() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            val old = f.calls.single()
            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            verify(exactly = 1) { old.cancel() }
            assertEquals("41.000000", f.requests.last().url.queryParameter("latitude"))
            assertEquals(2, f.requests.size)
        } finally { f.manager.liberar() }
    }

    @Test fun movingWhileOnlyTheCityIsPendingRespectsGpsThrottle() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler)) { _, _ -> awaitCancellation() }
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)

            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            assertEquals(1, f.requests.size)
            assertTrue(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun returningToTheLastFetchedAreaCancelsTheDistantPendingRequest() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)

            f.hold = true
            f.elapsed += 300_001L
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            assertEquals(2, f.requests.size)
            val distant = f.calls.last()

            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            verify(exactly = 1) { distant.cancel() }
            assertEquals(3, f.requests.size)
            assertEquals("40.000000", f.requests.last().url.queryParameter("latitude"))
            assertFalse(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun returningDuringTheNetworkCheckDoesNotRequestTheDistantArea() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)

            f.elapsed += 300_001L
            f.onNetworkCheck = {
                f.elapsed += 1_000L
                f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            }
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()

            assertEquals(listOf("40.000000"), f.requests.map { it.url.queryParameter("latitude") })
            assertFalse(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun aFixDuringTheFinalNetworkCheckCanFetchWithoutWaitingForGpsThrottle() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()

            f.elapsed += 300_001L
            f.onNetworkCheck = {
                f.onNetworkCheck = {
                    f.elapsed += 1_000L
                    f.onNetworkCheck = { f.online = false }
                    f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
                }
            }
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()

            val lastAttemptBeforeRetry = f.lastAttemptLatitude()
            f.online = true
            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
            runCurrent()

            assertEquals(listOf("40.000000", "42.000000"), f.requests.map { it.url.queryParameter("latitude") })
            assertEquals(40.0, lastAttemptBeforeRetry)
            assertFalse(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun replacingAnUnfinishedRequestSurvivesAnotherMoveDuringAdmission() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            val first = f.calls.single()

            f.elapsed += 1_000L
            f.onNetworkCheck = {
                f.elapsed += 1_000L
                f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
            }
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()

            verify(exactly = 1) { first.cancel() }
            assertEquals(listOf("40.000000", "42.000000"), f.requests.map { it.url.queryParameter("latitude") })
        } finally { f.manager.liberar() }
    }

    @Test fun replacementKeepsGpsThrottleExceptionUntilItAttemptsHttp() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.hold = true
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            val first = f.calls.single()

            f.elapsed += 1_000L
            f.onNetworkCheck = { f.onNetworkCheck = { f.online = false } }
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            verify(exactly = 1) { first.cancel() }
            assertEquals(1, f.requests.size)

            f.online = true
            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(42.0, f.elapsed))
            runCurrent()
            assertEquals(listOf("40.000000", "42.000000"), f.requests.map { it.url.queryParameter("latitude") })
        } finally { f.manager.liberar() }
    }

    @Test fun returningToTheLastFetchedAreaRestoresFreshnessWhileThrottled() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()

            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            assertTrue(f.manager.state.value.stale)

            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            assertFalse(f.manager.state.value.stale)
            assertFalse(f.manager.state.value.fromCache)
            assertEquals(1, f.requests.size)
        } finally { f.manager.liberar() }
    }

    @Test fun manualCoordinatesChangeWithGpsOffMarksLiveReadingStaleWhenOffline() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.disableGps()
        try {
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(1, f.requests.size)
            assertFalse(f.manager.state.value.stale)

            f.online = false
            f.setConfiguredCoordinates(41.3874, 2.1686)
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(1, f.requests.size)
            assertTrue(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    @Test fun editingConfiguredCoordinatesRejectsTheOldInFlightReading() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.disableGps()
            f.hold = true
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals("40.000000", f.requests.single().url.queryParameter("latitude"))

            f.setConfiguredCoordinates(41.0, -3.0)
            f.completeFirstRequest()
            runCurrent()
            assertNull(f.manager.state.value.tempCelsius)
            assertNull(f.cacheStore.load())

            f.hold = false
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals("41.000000", f.requests.last().url.queryParameter("latitude"))
            assertEquals(20, f.manager.state.value.tempCelsius)
        } finally { f.manager.liberar() }
    }

    @Test fun returningToTheCachedConfiguredAreaAfterRestartRestoresFreshnessOffline() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        try {
            f.disableGps()
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)
        } finally { f.manager.liberar() }

        f.online = false
        f.setConfiguredCoordinates(41.0, -3.0)
        val restarted = f.newManager()
        try {
            runCurrent()
            assertTrue(restarted.state.value.stale)

            f.setConfiguredCoordinates(40.0, -3.0)
            restarted.pedirConPrefs()
            runCurrent()
            assertEquals(20, restarted.state.value.tempCelsius)
            assertTrue(restarted.state.value.fromCache)
            assertFalse(restarted.state.value.stale)
            assertEquals(1, f.requests.size)
        } finally { restarted.liberar() }
    }

    @Test fun repeated1HzGpsFixesAfterMismatchDoNotPollNetworkDuringThrottle() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var dispatched = 0
        val f = Fixture(object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                dispatched++
                dispatcher.dispatch(context, block)
            }
        })
        try {
            f.manager.actualizarPosicionGps(fix(40.0, f.elapsed))
            runCurrent()
            assertEquals(1, f.requests.size)

            f.elapsed += 1_000L
            f.manager.actualizarPosicionGps(fix(41.0, f.elapsed))
            runCurrent()
            assertTrue(f.manager.state.value.stale)
            val checksAfterMismatch = f.networkChecks
            val workAfterMismatch = dispatched

            repeat(60) {
                f.elapsed += 1_000L
                f.manager.actualizarPosicionGps(fix(41.001 + it * 0.001, f.elapsed))
                runCurrent()
            }

            assertEquals(checksAfterMismatch, f.networkChecks)
            assertEquals(0, dispatched - workAfterMismatch)
            assertEquals(1, f.requests.size)
            f.elapsed = 400_000L
            f.manager.actualizarPosicionGps(fix(41.1, f.elapsed))
            runCurrent()
            assertEquals(2, f.requests.size)
            assertEquals("41.100000", f.requests.last().url.queryParameter("latitude"))
            assertFalse(f.manager.state.value.stale)
        } finally { f.manager.liberar() }
    }

    private fun fix(lat: Double, sampledMs: Long) = Location("gps").apply {
        latitude = lat; longitude = -3.0; elapsedRealtimeNanos = sampledMs * 1_000_000L
    }

    private class Fixture(
        private val dispatcher: CoroutineDispatcher,
        private val mainDispatcher: CoroutineDispatcher = dispatcher,
        private val resolveCity: suspend (Double, Double) -> WeatherCityResolver.City? =
            { _, _ -> WeatherCityResolver.City("Test") }
    ) {
        var elapsed = 100_000L
        var now = com.ruben.launcherruby.core.time.ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 10_000_000L
        var hold = false
        var online = true
        var networkChecks = 0
        var onNetworkCheck: (() -> Unit)? = null
        var failure: IOException? = null
        val requests = mutableListOf<Request>()
        val calls = mutableListOf<Call>()
        val callbacks = mutableListOf<Callback>()
        private val factory = mockk<Call.Factory>()
        private val context = RuntimeEnvironment.getApplication()
        val cityResolver = WeatherCityResolver(resolveCity)
        val cacheStore = WeatherCacheStore(
            context.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
        )
        fun lastAttemptLatitude(): Double? = cacheStore.snapshot().lastAttemptCoordinates?.latitude
        fun completeFirstRequest() = callbacks.first().onResponse(calls.first(), response(requests.first()))
        fun disableGps() {
            profile.putBoolean(Prefs.Key.GPS_ACTIVADO, false)
        }
        fun enableGps() {
            profile.putBoolean(Prefs.Key.GPS_ACTIVADO, true)
        }
        fun setConfiguredCoordinates(lat: Double, lon: Double) {
            profile.putCoordinates(lat, lon)
        }
        private val profile = ProfilePrefsManager(context).apply {
            putCoordinates(40.0, -3.0)
        }
        init {
            every { factory.newCall(any()) } answers {
                val request = firstArg<Request>()
                requests += request
                mockk<Call>(relaxed = true).also { call ->
                    calls += call
                    every { call.enqueue(any()) } answers {
                        val callback = firstArg<Callback>()
                        callbacks += callback
                        if (!hold) {
                            failure?.let { callback.onFailure(call, it) } ?: callback.onResponse(call, response(request))
                        }
                    }
                }
            }
        }
        val manager = newManager(cityResolver)

        private fun response(request: Request) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("fixture")
            .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build()

        fun newManager(resolver: WeatherCityResolver = WeatherCityResolver(resolveCity)) =
            WeatherManager(context, profile, dispatcher, mainDispatcher,
            lazy { WeatherApiClient(factory) }, resolver, { now }, { elapsed }, networkAvailable = {
                networkChecks++
                val duringCheck = onNetworkCheck
                onNetworkCheck = null
                duringCheck?.invoke()
                online
            })
    }
}
