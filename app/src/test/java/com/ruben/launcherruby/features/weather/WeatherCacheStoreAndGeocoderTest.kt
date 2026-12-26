package com.ruben.launcherruby.features.weather

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WeatherCacheStoreAndGeocoderTest {

    @Test
    fun perKeyCorruptionDoesNotWipeValidWeatherCacheWhileCorruptTempReturnsNull() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather_store_test_1", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WeatherCacheStore(prefs)
        val coords = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)
        store.saveSuccess(
            WeatherStateFactory.fromApi(22, "☀️", 0, "Madrid", fahrenheit = false, nowMs = 5_000L),
            coords,
            profileId = "PAPA"
        )

        // Corrupt a single non-temperature key (CITY as Int instead of String)
        prefs.edit().putInt(WeatherCacheKeys.CITY, 123).commit()
        val recovered = store.load(expectedProfile = "PAPA")
        assertNotNull(recovered)
        assertEquals(22, recovered?.tempCelsius)
        assertEquals("--", recovered?.cityName)

        // Corrupt both temperature keys -> must return null rather than synthesizing 0°C
        prefs.edit()
            .putString(WeatherCacheKeys.TEMP_CELSIUS, "bad")
            .putString(WeatherCacheKeys.TEMP_DISPLAY, "bad")
            .commit()
        assertNull(store.load(expectedProfile = "PAPA"))
    }

    @Test
    fun profileIsolationPreventsLeakingCacheAcrossProfiles() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather_store_test_2", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WeatherCacheStore(prefs)
        val coords = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)

        store.saveSuccess(
            WeatherStateFactory.fromApi(22, "☀️", 0, "Madrid", fahrenheit = false, nowMs = 5_000L),
            coords,
            profileId = "PAPA"
        )
        assertNotNull(store.load(expectedProfile = "PAPA"))
        assertNull(store.load(expectedProfile = "RUBEN"))
        assertEquals(0L, store.snapshot(expectedProfile = "RUBEN").lastAttemptMs)
    }

    @Test
    fun profileAndReadingComeFromTheSameSnapshotDuringReplacement() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather_store_profile_race", Context.MODE_PRIVATE)
        val writer = WeatherCacheStore(prefs)
        val madrid = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)
        val barcelona = WeatherLocationPolicy.Coordinates(41.3874, 2.1686)
        val papa = WeatherStateFactory.fromApi(22, "☀️", 0, "Madrid", fahrenheit = false, nowMs = 5_000L)
        val ruben = WeatherStateFactory.fromApi(17, "🌦️", 82, "Barcelona", fahrenheit = false, nowMs = 7_000L)
        writer.saveSuccess(papa, madrid, "PAPA")
        var replaced = false
        fun replaceOnce() {
            if (replaced) return
            replaced = true
            writer.saveSuccess(ruben, barcelona, "RUBEN")
        }
        val reader = WeatherCacheStore(object : SharedPreferences by prefs {
            override fun getAll(): MutableMap<String, *> = prefs.all.also { replaceOnce() }

            override fun getString(key: String?, defValue: String?): String? =
                prefs.getString(key, defValue).also { if (key == WeatherCacheKeys.PROFILE) replaceOnce() }
        })

        val result = reader.snapshot(expectedProfile = "PAPA")
        assertEquals("Madrid", result.reading?.cityName)
        assertEquals(22, result.reading?.tempCelsius)
        assertEquals(madrid, result.reading?.coordinates)
        assertEquals(madrid, result.lastAttemptCoordinates)
        assertEquals(5_000L, result.lastAttemptMs)
        assertNull(reader.load(expectedProfile = "PAPA"))
        val newer = reader.snapshot(expectedProfile = "RUBEN")
        assertEquals("Barcelona", newer.reading?.cityName)
        assertEquals("🌧️", newer.reading?.emoji)
        assertEquals(barcelona, newer.lastAttemptCoordinates)
        assertEquals(7_000L, newer.lastAttemptMs)

        writer.saveCity("Madrid Centro", barcelona, "PAPA")
        writer.recordAttempt(9_000L, madrid, "PAPA")
        val afterForeignAttempt = reader.snapshot(expectedProfile = "RUBEN")
        assertEquals("Barcelona", afterForeignAttempt.reading?.cityName)
        assertEquals(0L, afterForeignAttempt.lastAttemptMs)
        assertNull(afterForeignAttempt.lastAttemptCoordinates)
    }

    @Test
    fun saveCityIgnoresUpdateWhenStoredCoordinatesDoNotMatch() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather_store_test_3", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WeatherCacheStore(prefs)
        val madrid = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)
        val barcelona = WeatherLocationPolicy.Coordinates(41.3874, 2.1686)

        store.saveSuccess(
            WeatherStateFactory.fromApi(22, "☀️", 0, "Madrid", fahrenheit = false, nowMs = 5_000L),
            madrid,
            profileId = "PAPA"
        )
        store.saveCity("Barcelona", expectedCoordinates = barcelona, expectedProfile = "PAPA")
        assertEquals("Madrid", store.load(expectedProfile = "PAPA")?.cityName)

        store.saveCity("Madrid Centro", expectedCoordinates = madrid, expectedProfile = "PAPA")
        assertEquals("Madrid Centro", store.load(expectedProfile = "PAPA")?.cityName)
    }

    @Test
    fun geocoderSharesApiConnectionPoolAndRoundsCoordinatesToCoarseGrid() = runBlocking {
        val apiClient = WeatherApiClient.sharedHttpClient()
        val geocoderField = WeatherWebGeocoder::class.java.getDeclaredField("HTTP_CLIENT")
            .apply { isAccessible = true }.get(null) as OkHttpClient
        assertSame(apiClient.connectionPool, geocoderField.connectionPool)
        assertSame(apiClient.dispatcher, geocoderField.dispatcher)

        var capturedRequest: Request? = null
        val factory = Call.Factory { req ->
            capturedRequest = req
            object : Call {
                override fun request() = req
                override fun enqueue(responseCallback: okhttp3.Callback) {
                    responseCallback.onResponse(
                        this,
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"city":"Madrid"}""".toResponseBody())
                            .build()
                    )
                }
                override fun execute(): Response = error("Async only")
                override fun cancel() = Unit
                override fun isExecuted() = true
                override fun isCanceled() = false
                override fun timeout() = Timeout.NONE
                override fun clone() = this
            }
        }
        val city = WeatherWebGeocoder(factory).resolve(40.4167754, -3.7037904)
        assertEquals("Madrid", city)
        assertEquals("40.42", capturedRequest?.url?.queryParameter("latitude"))
        assertEquals("-3.7", capturedRequest?.url?.queryParameter("longitude"))
    }

    @Test
    fun saveCityRefusesClearedPrefsAndCorruptProfileFailsClosed() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather_store_test_4", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = WeatherCacheStore(prefs)
        val madrid = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)

        store.saveCity("Madrid", expectedCoordinates = madrid, expectedProfile = "PAPA")
        assertFalse(prefs.contains(WeatherCacheKeys.CITY))

        store.saveSuccess(
            WeatherStateFactory.fromApi(22, "☀️", 0, "Madrid", fahrenheit = false, nowMs = 5_000L),
            madrid,
            profileId = "PAPA"
        )
        prefs.edit().putInt(WeatherCacheKeys.PROFILE, 999).commit()
        assertNull(store.load(expectedProfile = "RUBEN"))
        assertNull(store.load(expectedProfile = "PAPA"))
    }

    @Test
    fun missingAttemptProfileFallsBackToReadingProfileToPreventCrossProfileThrottle() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("weather_store_attempt_legacy", Context.MODE_PRIVATE)
        prefs.edit().clear()
            .putString(WeatherCacheKeys.PROFILE, "PAPA")
            .putLong(WeatherCacheKeys.LAST_ATTEMPT, 5_000L)
            .commit()
        val store = WeatherCacheStore(prefs)

        assertEquals(0L, store.snapshot(expectedProfile = "RUBEN").lastAttemptMs)
        assertEquals(5_000L, store.snapshot(expectedProfile = "PAPA").lastAttemptMs)
    }
}
