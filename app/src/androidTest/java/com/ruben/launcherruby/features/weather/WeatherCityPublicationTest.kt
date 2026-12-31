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
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class WeatherCityPublicationTest {
    @Test fun queuedUnitRefreshCannotRestoreSupersededPreference() = runBlocking {
        val main = QueuedMainDispatcher()
        val io = QueuedMainDispatcher()
        val fixture = Fixture(main, ioDispatcher = io)
        try {
            io.runFirst()
            main.runFirst()
            io.runFirst()
            fixture.manager.actualizarTemperaturaCanbus(25)
            main.runFirst()
            fixture.profile.putString(Prefs.Key.UNIDAD_TEMP, "F")
            fixture.manager.refrescarPreferencias()
            io.runFirst()
            fixture.profile.putString(Prefs.Key.UNIDAD_TEMP, "C")
            fixture.manager.refrescarPreferencias()
            io.runFirst()
            main.drain()
            io.drain()
            main.drain()
            assertEquals("25°C", fixture.manager.state.value.textoCorto)
        } finally { fixture.close(); main.drain(); io.drain() }
    }

    @Test fun firstPublicationKeepsCachedCityForSameCoordinateCell() = runBlocking {
        var geocoderCalls = 0
        val resolver = WeatherCityResolver { _, _ -> geocoderCalls++; WeatherCityResolver.City("Madrid") }
        val cached = requireNotNull(resolver.resolve(40.4168, -3.7038))
        assertEquals("Madrid", cached.name)
        resolver.restore(40.4168, -3.7038, cached.name)
        val main = QueuedMainDispatcher()
        val fixture = Fixture(main, resolver)
        try {
            main.runFirst()
            fixture.manager.pedir(40.4170, -3.7040, true)
            main.runFirst()
            // Assert the first publication, before any queued city enrichment can run.
            assertEquals("20°C", fixture.manager.state.value.textoCorto)
            assertEquals("Madrid", fixture.manager.state.value.cityName)
            withTimeout(5_000L) {
                while (fixture.cache.load()?.cityName != "Madrid") delay(10L)
            }
            assertEquals(1, geocoderCalls)
        } finally { fixture.close(); main.drain() }
    }

    @Test fun differentCoordinateCellDoesNotReusePreviousCityOrDelayTemperature() = runBlocking {
        var calls = 0
        val entered = CompletableDeferred<Unit>()
        val city = CompletableDeferred<WeatherCityResolver.City?>()
        val resolver = WeatherCityResolver { _, _ ->
            calls++
            entered.complete(Unit)
            city.await()
        }
        resolver.restore(40.4168, -3.7038, "Madrid")
        val fixture = Fixture(cityResolverOverride = resolver)
        try {
            fixture.manager.pedir(41.3874, 2.1686, true)
            withTimeout(5_000L) { entered.await() }
            val reading = fixture.manager.state.value
            assertEquals("20°C", reading.textoCorto)
            assertEquals("--", reading.cityName)
            assertEquals("--", fixture.cache.load()?.cityName)
            city.complete(WeatherCityResolver.City("Barcelona"))
            val enriched = withTimeout(5_000L) { fixture.manager.state.first { it.cityName == "Barcelona" } }
            assertEquals(reading.copy(cityName = "Barcelona"), enriched)
            assertEquals(1, calls)
        } finally { fixture.close() }
    }

    @Test fun queuedCanPublicationCannotUndoNewerUnitsOrCity() = runBlocking {
        val main = QueuedMainDispatcher()
        val fixture = Fixture(main)
        try {
            main.runFirst() // Initial cache/unit restoration.
            fixture.manager.pedir(40.0, -3.0, true)
            main.runFirst() // Publish API reading.
            withTimeout(5_000L) { fixture.geocoderEntered.await() }

            fixture.manager.actualizarTemperaturaCanbus(25) // Keep this old snapshot queued.
            fixture.profile.putString(Prefs.Key.UNIDAD_TEMP, "F")
            fixture.manager.refrescarPreferencias()
            main.awaitCount(2)
            main.runLast() // Publish new units before the queued CAN update.
            assertEquals("77°F", fixture.manager.state.value.textoCorto)

            fixture.city.complete(WeatherCityResolver.City("Madrid"))
            main.awaitCount(2)
            main.runLast() // Enrich city before the old CAN publication.
            val latest = fixture.manager.state.value
            assertEquals("Madrid", latest.cityName)
            main.runFirst()
            assertEquals(latest, fixture.manager.state.value)
        } finally { fixture.close(); main.drain() }
    }

    @Test fun queuedCanSamplesAlwaysPublishLatestValueAndDuplicatesDoNotEnqueue() = runBlocking {
        val main = QueuedMainDispatcher()
        val fixture = Fixture(main)
        try {
            main.runFirst()
            fixture.manager.pedir(40.0, -3.0, true)
            main.runFirst()
            withTimeout(5_000L) { fixture.geocoderEntered.await() }
            fixture.manager.actualizarTemperaturaCanbus(25)
            fixture.manager.actualizarTemperaturaCanbus(26)
            repeat(20) { fixture.manager.actualizarTemperaturaCanbus(26) }
            assertEquals(2, main.count)
            main.runLast()
            assertEquals("26°C", fixture.manager.state.value.textoCorto)
            main.runFirst()
            assertEquals("26°C", fixture.manager.state.value.textoCorto)
            assertEquals(0, main.count)
            repeat(20) { fixture.manager.actualizarTemperaturaCanbus(26) }
            assertEquals(0, main.count)
        } finally { fixture.close(); main.drain() }
    }

    @Test fun releasingManagerDiscardsQueuedCanPublication() = runBlocking {
        val main = QueuedMainDispatcher()
        val fixture = Fixture(main)
        try {
            main.runFirst()
            fixture.manager.pedir(40.0, -3.0, true)
            main.runFirst()
            withTimeout(5_000L) { fixture.geocoderEntered.await() }
            val published = fixture.manager.state.value
            fixture.manager.actualizarTemperaturaCanbus(25)
            assertEquals(1, main.count)
            fixture.manager.liberar()
            main.drain()
            assertEquals(published, fixture.manager.state.value)
        } finally { fixture.close(); main.drain() }
    }

    @Test fun readingAndCacheArriveWhileGeocoderWaitsAndCityPreservesCanAndUnits() = runBlocking {
        val fixture = Fixture()
        try {
            fixture.manager.pedir(40.0, -3.0, true)
            withTimeout(5_000L) { fixture.geocoderEntered.await() }
            val initial = fixture.manager.state.value
            assertEquals("20°C", initial.textoCorto)
            assertEquals("--", initial.cityName)
            val timestamp = fixture.cache.load()?.lastFetchMs
            assertEquals(initial.updatedAtMs, timestamp)
            assertEquals(20, fixture.cache.load()?.tempCelsius)

            fixture.manager.actualizarTemperaturaCanbus(25)
            fixture.profile.putString(Prefs.Key.UNIDAD_TEMP, "F")
            fixture.manager.refrescarPreferencias()
            val beforeCity = withTimeout(5_000L) {
                fixture.manager.state.first { it.fuenteCanbus && it.textoCorto == "77°F" }
            }
            fixture.city.complete(WeatherCityResolver.City("Madrid"))
            val enriched = withTimeout(5_000L) { fixture.manager.state.first { it.cityName == "Madrid" } }
            assertEquals(beforeCity.copy(cityName = "Madrid"), enriched)
            withTimeout(5_000L) {
                while (fixture.cache.load()?.cityName != "Madrid") delay(10L)
            }
            assertEquals(timestamp, fixture.cache.load()?.lastFetchMs)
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
            fixture.city.complete(WeatherCityResolver.City("Late city"))
            assertEquals(initial, fixture.manager.state.value)
            assertEquals("--", fixture.cache.load()?.cityName)
            assertEquals(initial.updatedAtMs, fixture.cache.load()?.lastFetchMs)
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
            assertEquals(initial.updatedAtMs, fixture.cache.load()?.lastFetchMs)
        } finally { fixture.close() }
    }

    private class Fixture(
        mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
        cityResolverOverride: WeatherCityResolver? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        private val context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val profile = ProfilePrefsManager(context).apply { putString(Prefs.Key.UNIDAD_TEMP, "C") }
        val cache = WeatherCacheStore(context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE))
        val geocoderEntered = CompletableDeferred<Unit>()
        val geocoderExited = CompletableDeferred<Unit>()
        val city = CompletableDeferred<WeatherCityResolver.City?>()
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("controlled weather")
                .body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build()
        }.build()
        val manager = WeatherManager(context, profile, ioDispatcher, mainDispatcher,
            lazy { WeatherApiClient(client) }, cityResolverOverride ?: WeatherCityResolver { _, _ ->
                geocoderEntered.complete(Unit)
                try { city.await() } finally { geocoderExited.complete(Unit) }
            }, networkAvailable = { true })
        fun close() {
            manager.liberar()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
            context.clear()
        }
    }

    /** Tasks execute on Android Main; the test can force a delayed callback to run last. */
    private class QueuedMainDispatcher : CoroutineDispatcher() {
        private val queue = LinkedBlockingDeque<Runnable>()
        val count: Int get() = queue.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }
        suspend fun awaitCount(expected: Int) = withTimeout(5_000L) {
            while (count < expected) delay(10L)
        }
        fun runFirst() = run(queue.pollFirst(5, TimeUnit.SECONDS))
        fun runLast() = run(queue.pollLast(5, TimeUnit.SECONDS))
        fun drain() { while (queue.isNotEmpty()) run(queue.pollFirst()) }
        private fun run(task: Runnable?) {
            assertNotNull("Expected queued Main task", task)
            InstrumentationRegistry.getInstrumentation().runOnMainSync(task!!)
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
