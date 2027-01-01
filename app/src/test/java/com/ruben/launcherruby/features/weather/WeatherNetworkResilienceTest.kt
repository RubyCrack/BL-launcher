package com.ruben.launcherruby.features.weather

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WeatherNetworkResilienceTest {
    @Test fun sleepWakeDuringConnectivityCheckCannotAdmitOldRequest() = runTest {
        Fixture(this).use { f ->
            f.onNetworkCheck = {
                f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
                f.power.value = f.power.value.copy(powerAwake = true)
            }
            f.manager.pedirConPrefs()
            runCurrent()
            assertTrue(f.calls.isEmpty())
            assertFalse(f.apiClient.isInitialized())
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)
        }
    }

    @Test fun queuedRefreshCannotStartInAnotherPowerCycle() = runTest {
        Fixture(this).use { f ->
            f.manager.pedir(41.0, -3.0, true)
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
            f.power.value = f.power.value.copy(powerAwake = true)
            runCurrent()
            assertTrue(f.requests.isEmpty())
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(1, f.requests.size)
        }
    }

    @Test fun interruptedForecastCanRetryOnNormalResumeEvenIfNetworkReturnsLater() = runTest {
        Fixture(this).use { f ->
            f.hold = true
            f.manager.pedirConPrefs()
            runCurrent()
            val old = f.calls.single()
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
            runCurrent()
            verify(exactly = 1) { old.cancel() }
            f.power.value = f.power.value.copy(powerAwake = true)
            f.online = false
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(1, f.calls.size)
            f.online = true
            f.hold = false
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals(2, f.calls.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
            f.power.value = f.power.value.copy(powerRevision = 2)
            f.manager.pedirConPrefs()
            runCurrent()
            assertEquals("A published reading keeps its throttle after wake", 2, f.calls.size)
        }
    }

    @Test fun cachedForecastKeepsItsOwnAgeAcrossClockCorrectionsAndNewerAttempts() = runTest {
        Fixture(this).use { f ->
            f.appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                .putInt(WeatherCacheKeys.TEMP_CELSIUS, 18)
                .putLong(WeatherCacheKeys.LAST_FETCH, f.wall - 3_540_000L)
                .putLong(WeatherCacheKeys.LAST_ATTEMPT, f.wall)
                .commit()
            runCurrent()
            assertEquals(18, f.manager.state.value.tempCelsius)
            assertFalse(f.manager.state.value.stale)
            f.wall += 7_200_000L
            f.elapsed += 60_000L
            f.manager.refrescarPreferencias()
            runCurrent()
            assertFalse(f.manager.state.value.stale)
            f.wall -= 7_200_000L
            f.elapsed++
            f.manager.refrescarPreferencias()
            runCurrent()
            assertTrue(f.manager.state.value.stale)
        }
    }

    @Test fun powerOffBeforeResponseCannotPublishWhileTheObserverIsStillQueued() = runTest {
        Fixture(this).use { f ->
            f.beforeResponse = { f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1) }
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            assertNull(f.manager.state.value.tempCelsius)
            assertFalse(f.hasCachedTemperature())
        }
    }

    @Test fun futurePersistedAttemptDoesNotBlockRecoveryAfterNtpRollback() = runTest {
        Fixture(this, futureAttempt = true).use { f ->
            f.manager.pedir(40.0, -3.0); runCurrent()
            assertEquals(1, f.calls.size)
        }
    }

    @Test fun jitterRemainsPositiveAndCappedAtOneHour() {
        assertEquals(900_000L, WeatherPolicy.retryDelayMs(1, 0L))
        assertEquals(960_000L, WeatherPolicy.retryDelayMs(1, 60_000L))
        assertEquals(1_800_001L, WeatherPolicy.retryDelayMs(2, 1L))
        assertEquals(3_600_000L, WeatherPolicy.retryDelayMs(3, 60_000L))
        assertEquals(3_600_000L, WeatherPolicy.retryDelayMs(Int.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test fun aConflatedSleepWakeCycleStillRetiresTheInflightRequest() = runTest {
        Fixture(this).use { f ->
            f.hold = true
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            val old = f.calls.single()
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
            f.power.value = f.power.value.copy(powerAwake = true, powerRevision = 2)
            runCurrent()
            verify(exactly = 1) { old.cancel() }
            f.callbacks.single().onResponse(old, f.response(f.requests.single()))
            runCurrent()
            assertNull(f.manager.state.value.tempCelsius)
        }
    }

    @Test fun fiveDnsFailuresBackOffEvenForForcedRequestsAndWallClockJumps() = runTest {
        Fixture(this).use { f ->
            f.fail = true
            for ((index, delay) in listOf(900_000L, 1_800_000L, 3_600_000L, 3_600_000L, 3_600_000L).withIndex()) {
                f.manager.pedir(40.0, -3.0, true); runCurrent()
                assertEquals(index + 1, f.calls.size)
                f.wall += 7_200_000
                f.elapsed += delay - 1
                f.manager.pedir(42.0, -3.0, true); runCurrent()
                assertEquals("Forced and changed-coordinate requests must respect failure backoff", index + 1, f.calls.size)
                f.elapsed++
            }
        }
    }

    @Test fun offlineRequestsKeepA24HourCacheWithoutStartingHttp() = runTest {
        Fixture(this, cached = true).use { f ->
            f.online = false
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            assertTrue(f.calls.isEmpty())
            assertFalse(f.apiClient.isInitialized())
            assertEquals(20, f.manager.state.value.tempCelsius)
            assertTrue(f.manager.state.value.stale)
            assertTrue(f.manager.state.value.fromCache)
        }
    }

    @Test fun accOffCancelsInFlightCallAndLateResponsesCannotPublish() = runTest {
        Fixture(this).use { f ->
            f.hold = true
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            val old = f.calls.single()
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
            runCurrent()
            verify(exactly = 1) { old.cancel() }
            f.callbacks.single().onResponse(old, f.response(f.requests.single()))
            f.manager.pedir(42.0, -3.0, true); runCurrent()
            assertEquals(1, f.calls.size)
            assertNull(f.manager.state.value.tempCelsius)
            f.power.value = f.power.value.copy(powerAwake = true, powerRevision = 2)
            f.hold = false
            f.manager.pedir(42.0, -3.0, true); runCurrent()
            assertEquals(2, f.calls.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
        }
    }

    @Test fun concurrentProfileChangeAndWeatherRequestDoesNotDropProfileTransition() = runTest {
        Fixture(this, cached = true).use { f ->
            f.appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                .putString(WeatherCacheKeys.PROFILE, ProfilePrefsManager.PROFILE_PAPA)
                .commit()
            f.online = false
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)

            assertTrue(f.profilePrefs.setActiveProfile(ProfilePrefsManager.PROFILE_RUBEN))
            f.manager.refrescarPreferencias()
            f.manager.pedir(40.0, -3.0, true)
            runCurrent()

        assertNull(f.manager.state.value.tempCelsius)
            assertFalse(WeatherManager.cachedSnapshot(f.appContext).available)
        }
    }

    @Test fun cancelledPublicationAfterHttp200DoesNotPoisonLastFetchCoordinates() = runTest {
        Fixture(this).use { f ->
            f.beforeResponse = {
                // Simulate power loss after response body arrives on background thread, or use explicit hold + wake
            }
            f.hold = true
            f.manager.pedir(41.3874, 2.1686, true); runCurrent()
            val call1 = f.calls.single()
            // Respond then immediately power off before main publication applies
            f.callbacks.single().onResponse(call1, f.response(f.requests.single()))
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
            runCurrent()
            assertNull(f.manager.state.value.tempCelsius)
            assertFalse(f.hasCachedTemperature())

            f.power.value = f.power.value.copy(powerAwake = true, powerRevision = 2)
            f.elapsed += 300_000L
            f.hold = false
            val gps = android.location.Location("gps").apply {
                latitude = 41.3874; longitude = 2.1686; elapsedRealtimeNanos = f.elapsed * 1_000_000L
            }
            f.manager.actualizarPosicionGps(gps); runCurrent()
            assertEquals(2, f.calls.size)
            assertEquals(20, f.manager.state.value.tempCelsius)
        }
    }

    @Test fun gnssWallClockRollbackAndNtpRecoveryDoNotMarkLiveReadingStale() = runTest {
        Fixture(this).use { f ->
            f.wall = 1_800_000_000_000L
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            assertFalse(f.manager.state.value.stale)

            // Wall clock drops to 2018 while monotonic elapsed advances 5 minutes; then recovers to 2026.
            f.wall = 1_528_000_000_000L
            f.elapsed += 300_000L
            f.manager.refrescarPreferencias(); runCurrent()
            assertFalse(f.manager.state.value.stale)

            f.wall = 1_800_000_300_000L
            f.manager.refrescarPreferencias(); runCurrent()
            assertFalse(f.manager.state.value.stale)
        }
    }

    @Test fun liveReadingExpiresByElapsedTimeDespiteWallClockCorrections() = runTest {
        Fixture(this).use { f ->
            f.wall = 1_800_000_000_000L
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            assertEquals(20, f.manager.state.value.tempCelsius)

            f.elapsed += 60_000L
            f.wall += 7_200_000L
            f.manager.refrescarPreferencias(); runCurrent()
            assertFalse(f.manager.state.value.stale)

            f.elapsed += 3_540_001L
            f.wall -= 7_200_000L
            f.manager.refrescarPreferencias(); runCurrent()
            assertTrue(f.manager.state.value.stale)
        }
    }

    @Test fun anAttemptAtElapsedZeroStillThrottlesRequests() = runTest {
        Fixture(this).use { f ->
            f.elapsed = 0L
            f.manager.pedir(40.0, -3.0); runCurrent()
            f.manager.pedir(40.0, -3.0); runCurrent()
            assertEquals(1, f.calls.size)

            f.elapsed += 900_000L
            f.manager.pedir(40.0, -3.0); runCurrent()
            assertEquals(2, f.calls.size)
        }
    }

    @Test fun coldBootPreservesRecentThrottleEvenWhenElapsedIsSmallerThanWallAge() = runTest {
        Fixture(this).use { f ->
            // Re-seed an attempt 10s ago while current elapsed is only 5s, and recreate WeatherManager.
            f.manager.liberar()
            f.appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                .clear()
                .putLong(WeatherCacheKeys.LAST_ATTEMPT, f.wall - 10_000L)
                .commit()
            f.elapsed = 5_000L
            val dispatcher = StandardTestDispatcher(testScheduler)
            val rebooted = WeatherManager(
                f.appContext, f.profilePrefs, dispatcher, dispatcher,
                lazy { WeatherApiClient(f.managerFactoryForTest()) }, WeatherCityResolver { _, _ -> WeatherCityResolver.City("Test") },
                { f.wall }, { f.elapsed }, networkAvailable = { true }
            )
            try {
                rebooted.pedir(40.0, -3.0, ignorarThrottle = false); runCurrent()
                assertEquals(0, f.calls.size)
                f.elapsed += 890_000L
                rebooted.pedir(40.0, -3.0, ignorarThrottle = false); runCurrent()
                assertEquals(1, f.calls.size)
            } finally {
                rebooted.liberar()
            }
        }
    }

    @Test fun outOfBandResetAbortsInFlightCityAndWeatherCacheWrite() = runTest {
        Fixture(this).use { f ->
            f.hold = true
            f.manager.pedir(40.0, -3.0, true); runCurrent()
            assertTrue(f.profilePrefs.clearAllSettings())
            f.callbacks.single().onResponse(f.calls.single(), f.response(f.requests.single()))
            runCurrent()
            assertFalse(f.hasCachedTemperature())
        }
    }

    @Test fun cancellationOnPublicationStillPersistsThePublishedReading() = runTest {
        Fixture(this).use { f ->
            val observer = launch(UnconfinedTestDispatcher(testScheduler)) {
                f.manager.state.first { it.tempCelsius != null }
                f.manager.liberar()
            }
            f.manager.pedir(40.0, -3.0, true)
            runCurrent()
            observer.join()
            assertEquals(20, f.manager.state.value.tempCelsius)
            assertTrue(f.hasCachedTemperature())
        }
    }

    @Test fun offlineLiveCanbusReadingWithoutApiStateRemainsLiveNotStale() = runTest {
        Fixture(this).use { f ->
            f.online = false
            f.manager.actualizarTemperaturaCanbus(24); runCurrent()
            f.manager.pedir(40.0, -3.0, true); runCurrent()

            assertEquals(24, f.manager.state.value.tempCelsius)
            assertTrue(f.manager.state.value.fuenteCanbus)
            assertFalse(f.manager.state.value.stale)
            assertFalse(f.manager.state.value.fromCache)
        }
    }

    private class Fixture(test: TestScope, cached: Boolean = false, futureAttempt: Boolean = false) : AutoCloseable {
        var wall = com.ruben.launcherruby.core.time.ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 100_000_000L
        var elapsed = 100_000L
        var online = true
        var onNetworkCheck: (() -> Unit)? = null
        var fail = false
        var hold = false
        var beforeResponse: () -> Unit = {}
        val requests = mutableListOf<Request>()
        val calls = mutableListOf<Call>()
        val callbacks = mutableListOf<Callback>()
        private val connectivity = mockk<ConnectivityManager>()
        private val network = mockk<Network>()
        private val capabilities = mockk<NetworkCapabilities>()
        private val factory = mockk<Call.Factory>()
        val apiClient = lazy { WeatherApiClient(factory) }
        fun managerFactoryForTest(): Call.Factory = factory
        private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? =
                if (name == Context.CONNECTIVITY_SERVICE) connectivity else super.getSystemService(name)
        }
        val appContext: Context get() = context
        val profilePrefs = ProfilePrefsManager(context)
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true; get(null) as MutableStateFlow<McuState>
        }
        private val previousPower = power.value
        val manager: WeatherManager
        init {
            power.value = McuState()
            val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            prefs.edit().clear().commit()
            if (futureAttempt) prefs.edit().putLong(WeatherCacheKeys.LAST_ATTEMPT, wall + 7_200_000L).commit()
            if (cached) prefs.edit().putInt(WeatherCacheKeys.TEMP_CELSIUS, 20)
                .putLong(WeatherCacheKeys.LAST_FETCH, wall - 86_400_000L).commit()
            every { connectivity.activeNetwork } answers {
                val hook = onNetworkCheck
                onNetworkCheck = null
                hook?.invoke()
                if (online) network else null
            }
            every { connectivity.getNetworkCapabilities(network) } returns capabilities
            every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
            every { factory.newCall(any()) } answers {
                val request = firstArg<Request>(); requests += request
                mockk<Call>(relaxed = true).also { call ->
                    calls += call
                    every { call.enqueue(any()) } answers {
                        val callback = firstArg<Callback>(); callbacks += callback
                        if (!hold) {
                            beforeResponse()
                            if (fail) callback.onFailure(call, UnknownHostException("offline"))
                            else callback.onResponse(call, response(request))
                        }
                    }
                }
            }
            val dispatcher = StandardTestDispatcher(test.testScheduler)
            manager = WeatherManager(context, profilePrefs, dispatcher, dispatcher,
                apiClient, WeatherCityResolver { _, _ -> WeatherCityResolver.City("Test") },
                { wall }, { elapsed }, retryJitterMs = { 0L })
        }
        fun response(request: Request) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("fixture").body("""{"current_weather":{"temperature":20,"weathercode":3}}""".toResponseBody()).build()
        fun hasCachedTemperature() = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .contains(WeatherCacheKeys.TEMP_CELSIUS)
        override fun close() { manager.liberar(); power.value = previousPower }
    }
}
