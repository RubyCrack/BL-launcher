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
            f.elapsed += 60_001L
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

    private fun fix(lat: Double, sampledMs: Long) = Location("gps").apply {
        latitude = lat; longitude = -3.0; elapsedRealtimeNanos = sampledMs * 1_000_000L
    }

    private class Fixture(dispatcher: CoroutineDispatcher) {
        var elapsed = 100_000L
        var now = 10_000_000L
        var hold = false
        var failure: IOException? = null
        val requests = mutableListOf<Request>()
        val calls = mutableListOf<Call>()
        val callbacks = mutableListOf<Callback>()
        private val factory = mockk<Call.Factory>()
        private val context = RuntimeEnvironment.getApplication()
        fun disableGps() {
            context.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(Prefs.Key.GPS_ACTIVADO, false).apply()
        }
        private val profile = ProfilePrefsManager(context).apply {
            putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 40.0)
            putCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, -3.0)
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
                            failure?.let { callback.onFailure(call, it) } ?: callback.onResponse(call,
                                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                                    .message("fixture").body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build())
                        }
                    }
                }
            }
        }
        val manager = WeatherManager(context, profile, dispatcher, dispatcher,
            WeatherApiClient(factory), WeatherCityResolver { _, _ -> "Test" }, { now }, { elapsed }, networkAvailable = { true })
    }
}
