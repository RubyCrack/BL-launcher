package com.ruben.launcherruby.features.weather

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.location.Location
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class WeatherRecoveryTest {
    @Test fun gpsRetriesFirstOfflineRequestOnlyAfterFiveMinutes() = runBlocking {
        val f = Fixture()
        try {
            f.status.set(503)
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            f.manager.actualizarPosicionGps(location(41.0, 2.0))
            delay(50L)
            assertEquals(1, f.urls.size)
            f.now.addAndGet(300_001L)
            f.status.set(200)
            f.manager.actualizarPosicionGps(location(41.0, 2.0))
            f.awaitIdle(2)
            assertEquals(20, f.manager.state.value.tempCelsius)
            assertTrue(f.urls.last().contains("latitude=41.000000&longitude=2.000000"))
        } finally { f.close() }
    }

    @Test fun throttledRequestStillMarksAnExpiredLiveReadingStale() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            f.now.addAndGet(55 * 60_000L)
            f.status.set(503)
            f.manager.pedirConPrefs(true)
            f.awaitIdle(2)
            assertFalse(f.manager.state.value.stale)
            f.now.addAndGet(10 * 60_000L)
            f.manager.pedirConPrefs()
            withTimeout(5_000L) { f.manager.state.first { it.stale } }
            assertEquals(2, f.urls.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
            f.manager.actualizarTemperaturaCanbus(25)
            withTimeout(5_000L) { f.manager.state.first { it.tempCelsius == 25 } }
            assertTrue(f.manager.state.value.stale)
            f.now.addAndGet(5 * 60_000L)
            f.status.set(200)
            f.manager.pedirConPrefs()
            f.awaitIdle(3)
            assertFalse(f.manager.state.value.stale)
            assertEquals(25, f.manager.state.value.tempCelsius)
        } finally { f.close() }
    }

    @Test fun gpsCanRefreshRestoredCacheWithOrWithoutSavedCoordinates() = runBlocking {
        for (legacy in listOf(false, true)) {
            val f = Fixture()
            try {
                f.manager.pedir(40.0, -3.0, true)
                f.awaitIdle(1)
                assertEquals(WeatherLocationPolicy.Coordinates(40.0, -3.0), f.cache.load()?.coordinates)
                f.manager.liberar()
                if (legacy) f.prefs.edit().remove(WeatherCacheKeys.LATITUDE).remove(WeatherCacheKeys.LONGITUDE).commit()
                f.manager = f.newManager()
                withTimeout(5_000L) { f.manager.state.first { it.tempCelsius != null } }
                f.manager.actualizarPosicionGps(location(41.0, 2.0))
                delay(50L)
                assertEquals(1, f.urls.size)
                f.now.addAndGet(300_001L)
                f.manager.actualizarPosicionGps(location(41.0, 2.0))
                f.awaitIdle(2)
                assertEquals(WeatherLocationPolicy.Coordinates(41.0, 2.0), f.cache.load()?.coordinates)
            } finally { f.close() }
        }
    }

    @Test fun invalidCoordinatesDoNotReplaceGoodGpsOrConsumeTheThrottle() = runBlocking {
        val f = Fixture()
        try {
            f.manager.actualizarPosicionGps(location(41.0, 2.0))
            f.awaitIdle(1)
            val attempt = f.cache.lastAttemptMs()
            for ((lat, lon) in listOf(Double.NaN to 0.0, 91.0 to 0.0, 0.0 to Double.POSITIVE_INFINITY, 0.0 to -181.0)) {
                f.manager.actualizarPosicionGps(location(lat, lon))
                f.manager.pedir(lat, lon, true)
            }
            delay(50L)
            assertEquals(1, f.urls.size)
            assertEquals(attempt, f.cache.lastAttemptMs())
            f.now.addAndGet(900_001L)
            f.manager.pedirConPrefs()
            f.awaitIdle(2)
            assertTrue(f.urls.last().contains("latitude=41.000000&longitude=2.000000"))
        } finally { f.close() }
    }

    @Test fun typedPreferenceCorruptionIsAbsentAndNextSuccessRepairsIt() = runBlocking {
        val f = Fixture()
        try {
            f.manager.liberar()
            f.prefs.edit().putString(WeatherCacheKeys.TEMP_CELSIUS, "bad")
                .putString(WeatherCacheKeys.LAST_FETCH, "bad")
                .putString(WeatherCacheKeys.LAST_ATTEMPT, "bad").commit()
            assertNull(f.cache.load())
            assertEquals(0L, f.cache.lastFetchMs())
            assertEquals(0L, f.cache.lastAttemptMs())
            assertFalse(WeatherManager.cachedSnapshot(f.context).available)
            f.manager = f.newManager()
            f.manager.pedirConPrefs()
            f.awaitIdle(1)
            assertEquals(20, f.cache.load()?.tempCelsius)
            assertEquals(f.now.get(), f.cache.lastFetchMs())
        } finally { f.close() }
    }

    @Test fun releasedManagerDoesNotResumeFromGpsOrExplicitRefresh() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            val state = f.manager.state.value
            f.manager.liberar()
            f.now.addAndGet(7_200_000L)
            f.manager.actualizarPosicionGps(location(41.0, 2.0))
            f.manager.pedirConPrefs(true)
            f.manager.refrescarPreferencias()
            delay(50L)
            assertEquals(1, f.urls.size)
            assertEquals(state, f.manager.state.value)
        } finally { f.close() }
    }

    private fun location(latitude: Double, longitude: Double) = Location("gps").apply {
        this.latitude = latitude; this.longitude = longitude
    }

    private class Fixture {
        val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val cache = WeatherCacheStore(prefs)
        val now = AtomicLong(10_000_000L)
        val status = AtomicInteger(200)
        val urls = ConcurrentLinkedQueue<String>()
        private val profile = ProfilePrefsManager(context).apply { putString(Prefs.Key.UNIDAD_TEMP, "C") }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            urls += chain.request().url.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status.get()).message("controlled")
                .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build()
        }.build()
        var manager = newManager()
        fun newManager() = WeatherManager(context, profile, Dispatchers.IO, Dispatchers.Main,
            WeatherApiClient(client), WeatherCityResolver { _, _ -> "Test" }, now::get)
        suspend fun awaitIdle(expectedCalls: Int) = withTimeout(5_000L) {
            val coordinator = WeatherManager::class.java.getDeclaredField("requestCoordinator")
                .apply { isAccessible = true }.get(manager) as WeatherRequestCoordinator
            while (true) {
                if (urls.size >= expectedCalls) {
                    val lease = coordinator.tryStart(now.get(), 0L, 0L, 0L, true)
                    if (lease != null) { lease.close(); break }
                }
                delay(10L)
            }
        }
        fun close() {
            manager.liberar()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
            context.clear()
        }
    }
    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val prefix = "WeatherRecovery_${UUID.randomUUID()}_"
        private val files = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        @Synchronized override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = prefix + name
            files.add(isolated)
            return baseContext.getSharedPreferences(isolated, mode)
        }
        @Synchronized fun clear() { files.forEach { baseContext.deleteSharedPreferences(it) } }
    }
}
