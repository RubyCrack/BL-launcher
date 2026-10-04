package com.ruben.launcherruby.features.weather

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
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

@RunWith(AndroidJUnit4::class)
class WeatherCityPublicationTest {
    @Test fun readingAndCacheArriveWhileGeocoderWaitsAndCityPreservesCanAndUnits() = runBlocking {
        val fixture = Fixture()
        try {
            fixture.manager.pedir(40.0, -3.0, true)
            withTimeout(5_000L) { fixture.geocoderEntered.await() }
            val initial = fixture.manager.state.value
            assertEquals("20°C", initial.textoCorto)
            assertEquals("--", initial.cityName)
            val timestamp = fixture.cache.lastFetchMs()
            assertEquals(initial.updatedAtMs, timestamp)
            assertEquals(20, fixture.cache.load()?.tempCelsius)

            fixture.manager.actualizarTemperaturaCanbus(25)
            fixture.profile.putString(Prefs.Key.UNIDAD_TEMP, "F")
            fixture.manager.refrescarPreferencias()
            val beforeCity = withTimeout(5_000L) {
                fixture.manager.state.first { it.fuenteCanbus && it.textoCorto == "77°F" }
            }
            fixture.city.complete("Madrid")
            val enriched = withTimeout(5_000L) { fixture.manager.state.first { it.cityName == "Madrid" } }
            assertEquals(beforeCity.copy(cityName = "Madrid"), enriched)
            withTimeout(5_000L) {
                while (fixture.cache.load()?.cityName != "Madrid") delay(10L)
            }
            assertEquals(timestamp, fixture.cache.lastFetchMs())
            assertEquals(20, fixture.cache.load()?.tempCelsius)
            fixture.manager.actualizarTemperaturaCanbus(null)
            val fallback = withTimeout(5_000L) { fixture.manager.state.first { !it.fuenteCanbus } }
            assertEquals("68°F", fallback.textoCorto)
            assertEquals("Madrid", fallback.cityName)
        } finally { fixture.close() }
    }

    @Test fun releasingManagerCancelsGeocoderAndKeepsPublishedReadingAndCache() = runBlocking {
        val fixture = Fixture()
        try {
            fixture.manager.pedir(40.0, -3.0, true)
            withTimeout(5_000L) { fixture.geocoderEntered.await() }
            val initial = fixture.manager.state.value
            fixture.manager.liberar()
            withTimeout(5_000L) { fixture.geocoderExited.await() }
            fixture.city.complete("Late city")
            assertEquals(initial, fixture.manager.state.value)
            assertEquals("--", fixture.cache.load()?.cityName)
            assertEquals(initial.updatedAtMs, fixture.cache.lastFetchMs())
        } finally { fixture.close() }
    }

    @Test fun unavailableCityKeepsSuccessfulWeatherWithoutRefreshOrFakeFailure() = runBlocking {
        val fixture = Fixture()
        try {
            fixture.manager.pedir(40.0, -3.0, true)
            withTimeout(5_000L) { fixture.geocoderEntered.await() }
            val initial = fixture.manager.state.value
            fixture.city.complete(null)
            withTimeout(5_000L) { fixture.geocoderExited.await() }
            assertEquals(initial, fixture.manager.state.value)
            assertFalse(initial.stale)
            assertFalse(initial.fromCache)
            assertEquals(initial.updatedAtMs, fixture.cache.lastFetchMs())
        } finally { fixture.close() }
    }

    private class Fixture {
        private val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val profile = ProfilePrefsManager(context).apply { putString(Prefs.Key.UNIDAD_TEMP, "C") }
        val cache = WeatherCacheStore(context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE))
        val geocoderEntered = CompletableDeferred<Unit>()
        val geocoderExited = CompletableDeferred<Unit>()
        val city = CompletableDeferred<String?>()
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("controlled weather")
                .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build()
        }.build()
        val manager = WeatherManager(context, profile, Dispatchers.IO, Dispatchers.Main,
            WeatherApiClient(client), WeatherCityResolver { _, _ ->
                geocoderEntered.complete(Unit)
                try { city.await() } finally { geocoderExited.complete(Unit) }
            })
        fun close() {
            manager.liberar()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
            context.clear()
        }
    }

    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val prefix = "WeatherCityTest_${UUID.randomUUID()}_"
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
