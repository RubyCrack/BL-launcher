package com.ruben.launcherruby.features.weather

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.location.Location
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.time.ClockSanity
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class WeatherRecoveryTest {
    @Test fun firstForecastInitializesTheTransportOnTheNetworkDispatcher() = runBlocking {
        val f = Fixture()
        try {
            withContext(Dispatchers.Main) {
                assertNull(f.apiClientThread)
                f.manager.pedir(40.0, -3.0, true)
            }
            val weather = withTimeout(5_000L) { f.manager.state.first { it.tempCelsius != null } }
            assertNotNull(f.apiClientThread)
            assertNotSame(Looper.getMainLooper().thread, f.apiClientThread)
            assertEquals(20, weather.tempCelsius)
        } finally { f.close() }
    }

    @Test fun movedGpsInvalidatesLiveWeatherBeforeThrottleAllowsAnotherRequest() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            assertFalse(f.manager.state.value.stale)
            f.manager.actualizarPosicionGps(f.location(40.001, -3.0))
            delay(50L)
            assertFalse(f.manager.state.value.stale)
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            withTimeout(5_000L) { f.manager.state.first { it.stale } }
            f.awaitIdle(1)
            assertEquals(1, f.urls.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
            f.elapsed.addAndGet(300_001L)
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            f.awaitIdle(2)
            assertFalse(f.manager.state.value.stale)
            assertEquals(WeatherLocationPolicy.Coordinates(41.0, 2.0), f.cache.load()?.coordinates)
        } finally { f.close() }
    }

    @Test fun oldLocationResponseCannotBecomeFreshWhileGpsReplacementIsPending() = runBlocking {
        val f = Fixture()
        val oldEntered = CountDownLatch(1)
        val releaseOld = CountDownLatch(1)
        val oldResponseReady = CountDownLatch(1)
        val replacementEntered = CountDownLatch(1)
        val releaseReplacement = CountDownLatch(1)
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            f.beforeResponse = {
                oldEntered.countDown()
                check(releaseOld.await(5, TimeUnit.SECONDS))
                oldResponseReady.countDown()
            }
            f.manager.pedir(40.0, -3.0, true)
            assertTrue(oldEntered.await(3, TimeUnit.SECONDS))
            f.beforeResponse = {
                replacementEntered.countDown()
                check(releaseReplacement.await(5, TimeUnit.SECONDS))
            }
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            withTimeout(5_000L) { f.manager.state.first { it.stale } }
            assertTrue(replacementEntered.await(3, TimeUnit.SECONDS))
            assertEquals(3, f.urls.size)
            releaseOld.countDown()
            assertTrue(oldResponseReady.await(3, TimeUnit.SECONDS))
            assertTrue(f.manager.state.value.stale)
            assertEquals(WeatherLocationPolicy.Coordinates(40.0, -3.0), f.cache.load()?.coordinates)

            releaseReplacement.countDown()
            f.awaitIdle(3)
            assertFalse(f.manager.state.value.stale)
            assertEquals(WeatherLocationPolicy.Coordinates(41.0, 2.0), f.cache.load()?.coordinates)
        } finally {
            releaseOld.countDown()
            releaseReplacement.countDown()
            f.close()
        }
    }

    @Test fun legacyCacheWithoutAttemptCoordinatesRetainsThrottleUntilDestinationChanges() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedirConPrefs()
            f.awaitIdle(1)
            f.manager.liberar()
            f.prefs.edit().remove(WeatherCacheKeys.ATTEMPT_LATITUDE)
                .remove(WeatherCacheKeys.ATTEMPT_LONGITUDE).commit()
            f.manager = f.newManager()
            f.manager.pedirConPrefs()
            withTimeout(5_000L) { f.manager.state.first { it.tempCelsius != null } }
            delay(100L)
            assertEquals(1, f.urls.size)
            f.profile.putCoordinates(41.0, -3.0)
            f.manager.pedirConPrefs()
            f.awaitIdle(2)
            assertEquals(WeatherLocationPolicy.Coordinates(41.0, -3.0), f.cache.load()?.coordinates)
        } finally { f.close() }
    }

    @Test fun newConfiguredDestinationCancelsOldHttpBeforePublishingItsResponse() = runBlocking {
        val f = Fixture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            f.beforeResponse = {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            f.manager.pedirConPrefs()
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            f.beforeResponse = {}
            f.profile.putCoordinates(41.0, 2.0)
            f.manager.pedirConPrefs()
            f.awaitIdle(2)
            release.countDown()
            assertEquals(WeatherLocationPolicy.Coordinates(41.0, 2.0), f.cache.load()?.coordinates)
            assertFalse(f.manager.state.value.stale)
            delay(100L)
            assertEquals(WeatherLocationPolicy.Coordinates(41.0, 2.0), f.cache.load()?.coordinates)
        } finally { release.countDown(); f.close() }
    }

    @Test fun disablingGpsUsesConfiguredCoordinatesInsteadOfRetainedFix() = runBlocking {
        val f = Fixture()
        try {
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            f.awaitIdle(1)
            f.prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, false).commit()
            f.manager.pedirConPrefs()
            f.awaitIdle(2)
            assertEquals(WeatherLocationPolicy.Coordinates(40.0, -3.0), f.cache.load()?.coordinates)
        } finally { f.close() }
    }

    @Test fun concurrentConfiguredRefreshesKeepTheNewDestinationAndCoalesceItsRequest() = runBlocking {
        val f = Fixture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            f.beforeResponse = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
            f.manager.pedirConPrefs()
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            f.beforeResponse = {}
            f.profile.putCoordinates(42.0, -3.0)
            coroutineScope {
                repeat(32) { launch(Dispatchers.IO) { f.manager.pedirConPrefs() } }
            }
            f.awaitIdle(2)
            release.countDown()
            assertEquals(2, f.urls.size)
            assertEquals(WeatherLocationPolicy.Coordinates(42.0, -3.0), f.cache.load()?.coordinates)
        } finally { release.countDown(); f.close() }
    }

    @Test fun configuredLocationChangeRefreshesImmediatelyAndSameTargetKeepsThrottle() = runBlocking {
        val f = Fixture()
        try {
            f.profile.putCoordinates(40.0, -3.0)
            f.manager.pedirConPrefs()
            f.awaitIdle(1)
            f.profile.setActiveProfile(ProfilePrefsManager.PROFILE_RUBEN)
            f.profile.putCoordinates(41.0, 2.0)
            f.manager.pedirConPrefs()
            f.awaitIdle(2)
            assertTrue(f.urls.last().contains("latitude=41.000000&longitude=2.000000"))
            f.manager.pedirConPrefs()
            delay(100L)
            assertEquals(2, f.urls.size)
        } finally { f.close() }
    }

    @Test fun failedNewLocationKeepsOldReadingStaleAndBackoffSurvivesRestart() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            f.profile.putCoordinates(41.0, 2.0)
            f.status.set(503)
            f.manager.pedirConPrefs()
            f.awaitIdle(2)
            assertTrue(f.manager.state.value.stale)
            assertTrue(f.manager.state.value.fromCache)
            assertEquals(WeatherLocationPolicy.Coordinates(40.0, -3.0), f.cache.load()?.coordinates)
            f.manager.liberar()
            f.manager = f.newManager()
            f.manager.pedirConPrefs()
            withTimeout(5_000L) { f.manager.state.first { it.stale } }
            delay(100L)
            assertEquals(2, f.urls.size)
            f.elapsed.addAndGet(900_001L)
            f.status.set(200)
            f.manager.pedirConPrefs()
            f.awaitIdle(3)
            assertFalse(f.manager.state.value.stale)
        } finally { f.close() }
    }

    @Test fun corruptAttemptMetadataDoesNotDiscardUsableWeatherCache() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            f.manager.liberar()
            f.prefs.edit().putString(WeatherCacheKeys.LAST_ATTEMPT, "bad").commit()
            assertEquals(20, f.cache.load()?.tempCelsius)
            assertEquals(0L, f.cache.snapshot().lastAttemptMs)
            assertTrue(WeatherManager.cachedSnapshot(f.context).available)
        } finally { f.close() }
    }

    @Test fun gpsRetriesFirstOfflineRequestOnlyAfterFailureBackoff() = runBlocking {
        val f = Fixture()
        try {
            f.status.set(503)
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            delay(50L)
            assertEquals(1, f.urls.size)
            f.elapsed.addAndGet(300_001L)
            f.status.set(200)
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            delay(50L)
            assertEquals(1, f.urls.size)
            f.elapsed.addAndGet(600_000L)
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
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
            f.elapsed.addAndGet(55 * 60_000L)
            f.status.set(503)
            f.manager.pedirConPrefs(true)
            f.awaitIdle(2)
            assertFalse(f.manager.state.value.stale)
            f.elapsed.addAndGet(10 * 60_000L)
            f.manager.pedirConPrefs()
            withTimeout(5_000L) { f.manager.state.first { it.stale } }
            assertEquals(2, f.urls.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
            f.manager.actualizarTemperaturaCanbus(25)
            withTimeout(5_000L) { f.manager.state.first { it.tempCelsius == 25 } }
            assertTrue(f.manager.state.value.stale)
            f.elapsed.addAndGet(5 * 60_000L + 1L)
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
                f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
                delay(50L)
                assertEquals(1, f.urls.size)
                f.elapsed.addAndGet(300_001L)
                f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
                f.awaitIdle(2)
                assertEquals(WeatherLocationPolicy.Coordinates(41.0, 2.0), f.cache.load()?.coordinates)
            } finally { f.close() }
        }
    }

    @Test fun invalidCoordinatesDoNotReplaceGoodGpsOrConsumeTheThrottle() = runBlocking {
        val f = Fixture()
        try {
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            f.awaitIdle(1)
            val attempt = f.cache.snapshot().lastAttemptMs
            for ((lat, lon) in listOf(Double.NaN to 0.0, 91.0 to 0.0, 0.0 to Double.POSITIVE_INFINITY, 0.0 to -181.0)) {
                f.manager.actualizarPosicionGps(f.location(lat, lon))
                f.manager.pedir(lat, lon, true)
            }
            delay(50L)
            assertEquals(1, f.urls.size)
            assertEquals(attempt, f.cache.snapshot().lastAttemptMs)
            f.elapsed.addAndGet(900_001L)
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
            assertEquals(0L, f.cache.load()?.lastFetchMs ?: 0L)
            assertEquals(0L, f.cache.snapshot().lastAttemptMs)
            assertFalse(WeatherManager.cachedSnapshot(f.context).available)
            f.manager = f.newManager()
            f.manager.pedirConPrefs()
            f.awaitIdle(1)
            assertEquals(20, f.cache.load()?.tempCelsius)
            assertEquals(f.wallNowMs(), f.cache.load()?.lastFetchMs ?: 0L)
        } finally { f.close() }
    }

    @Test fun releasedManagerDoesNotResumeFromGpsOrExplicitRefresh() = runBlocking {
        val f = Fixture()
        try {
            f.manager.pedir(40.0, -3.0, true)
            f.awaitIdle(1)
            val state = f.manager.state.value
            f.manager.liberar()
            f.elapsed.addAndGet(7_200_000L)
            f.manager.actualizarPosicionGps(f.location(41.0, 2.0))
            f.manager.pedirConPrefs(true)
            f.manager.refrescarPreferencias()
            delay(50L)
            assertEquals(1, f.urls.size)
            assertEquals(state, f.manager.state.value)
        } finally { f.close() }
    }

    private class Fixture {
        val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val cache = WeatherCacheStore(prefs)
        val elapsed = AtomicLong(10_000_000L)
        fun wallNowMs(): Long = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + elapsed.get()
        val status = AtomicInteger(200)
        val urls = ConcurrentLinkedQueue<String>()
        val profile = ProfilePrefsManager(context).apply {
            putString(Prefs.Key.UNIDAD_TEMP, "C")
            putCoordinates(40.0, -3.0)
        }
        @Volatile var beforeResponse: () -> Unit = {}
        @Volatile var apiClientThread: Thread? = null
            private set
        private val client = lazy {
            OkHttpClient.Builder().addInterceptor { chain ->
                urls += chain.request().url.toString()
                beforeResponse()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status.get()).message("controlled")
                    .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build()
            }.build()
        }
        var manager = newManager()
        fun newManager() = WeatherManager(
            context,
            profile,
            DispatcherProvider.network,
            Dispatchers.Main,
            lazy {
                apiClientThread = Thread.currentThread()
                WeatherApiClient(client.value)
            },
            WeatherCityResolver { _, _ -> WeatherCityResolver.City("Test") },
            ::wallNowMs,
            elapsedNowMs = elapsed::get,
            networkAvailable = { true },
            retryJitterMs = { 0L }
        )
        fun location(latitude: Double, longitude: Double) = Location("gps").apply {
            val elapsedMs = elapsed.incrementAndGet()
            this.latitude = latitude
            this.longitude = longitude
            elapsedRealtimeNanos = elapsedMs * 1_000_000L
        }
        suspend fun awaitIdle(expectedCalls: Int) = withTimeout(5_000L) {
            val scope = WeatherManager::class.java.getDeclaredField("scope")
                .apply { isAccessible = true }.get(manager) as CoroutineScope
            while (true) {
                if (urls.size >= expectedCalls && scope.coroutineContext[Job]!!.children.none { it.isActive }) break
                delay(10L)
            }
        }
        fun close() {
            manager.liberar()
            if (client.isInitialized()) {
                val http = client.value
                http.dispatcher.executorService.shutdown()
                check(http.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS))
                http.connectionPool.evictAll()
            }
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
