package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeLocationGpsIntegrityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun falseAndThrowingGnssRegistrationRecoverOnAcceptedFixes() = onMain {
        val callbacks = mutableListOf<GnssStatus.Callback>()
        val fixture = Fixture(registerGnss = { callback ->
            callbacks += callback
            when (callbacks.size) {
                1 -> false
                2 -> throw IllegalStateException("OEM registration failed")
                else -> true
            }
        })
        try {
            fixture.registerGnss()
            assertNull(field(fixture.controller, "gnssCallback"))
            val sample = SystemClock.elapsedRealtime() - 1_000
            fixture.listener.onLocationChanged(fix(sample))
            assertNull(field(fixture.controller, "gnssCallback"))
            fixture.listener.onLocationChanged(fix(sample + 1))
            fixture.listener.onLocationChanged(fix(sample + 2))
            assertEquals(3, callbacks.size)
            assertFalse(active(callbacks[0]))
            assertFalse(active(callbacks[1]))
            assertTrue(active(callbacks[2]))
            assertSame(callbacks[2], field(fixture.controller, "gnssCallback"))
            fixture.controller.stopGpsForScreenStop()
            assertFalse(active(callbacks[2]))
            assertNull(field(fixture.controller, "gnssCallback"))
        } finally { fixture.close() }
    }

    @Test fun gnssRetriesAreBoundedAndScreenStopRestoresTheBudget() = onMain {
        val callbacks = mutableListOf<GnssStatus.Callback>()
        val fixture = Fixture(registerGnss = { callback -> callbacks += callback; false })
        try {
            repeat(8) { fixture.registerGnss() }
            assertEquals(4, callbacks.size)
            assertTrue(callbacks.all { !active(it) })
            fixture.controller.stopGpsForScreenStop()
            fixture.registerGnss()
            assertEquals(5, callbacks.size)
            assertFalse(active(callbacks.last()))
        } finally { fixture.close() }
    }

    @Test fun staleFutureAndDuplicateFixesCannotRefreshHealthOrPublishUi() = onMain {
        var registrations = 0
        val fixture = Fixture(registerGnss = { registrations++; false })
        try {
            val before = LauncherEventBus.health.value
            val now = SystemClock.elapsedRealtime()
            for (sample in listOf(0L, now - 15_001, now + 60_000)) {
                fixture.listener.onLocationChanged(fix(sample))
            }
            assertEquals(before, LauncherEventBus.health.value)
            assertEquals(0, registrations)
            assertTrue(fixture.speeds.isEmpty())
            assertTrue(fixture.map.isEmpty())
            assertTrue(fixture.weather.isEmpty())
            assertTrue(fixture.statuses.isEmpty())

            val accepted = fix(now - 1_000)
            fixture.listener.onLocationChanged(accepted)
            val afterAccepted = LauncherEventBus.health.value
            fixture.listener.onLocationChanged(accepted)
            assertEquals(afterAccepted, LauncherEventBus.health.value)
            assertEquals(1, registrations)
            assertEquals(1, fixture.speeds.size)
            assertEquals(1, fixture.map.size)
            assertEquals(1, fixture.weather.size)
            assertEquals(listOf(HomeGpsStatus.FRESH), fixture.statuses)
        } finally { fixture.close() }
    }

    @Test fun delayedAcceptedFixKeepsItsMeasurementTimeAndExpiresWithoutANewFreshWindow() {
        val expired = CountDownLatch(1)
        var fixture: Fixture? = null
        try {
            onMain {
                val created = Fixture(onExpired = { expired.countDown() })
                fixture = created
                val sample = SystemClock.elapsedRealtime() - 14_000
                created.listener.onLocationChanged(fix(sample))
                assertEquals(sample, LauncherEventBus.health.value.lastGpsFixAtMs)
                assertEquals(sample, created.controller.speedSnapshot.lastFixAtMs)
                assertTrue(SystemClock.elapsedRealtime() - LauncherEventBus.health.value.lastGpsFixAtMs >= 14_000)
            }
            assertTrue("Old fix must expire in its remaining second", expired.await(3, TimeUnit.SECONDS))
            onMain {
                assertEquals(-1, requireNotNull(fixture).controller.speedSnapshot.speedKmh)
                assertEquals(HomeGpsStatus.STALE, requireNotNull(fixture).statuses.last())
            }
        } finally { onMain { fixture?.close() } }
    }

    @Test fun replacementListenerCannotReplaceNewerMovingGpsWithOlderStoppedSpeed() = onMain {
        val first = Fixture()
        var replacement: Fixture? = null
        try {
            val sampledAtMs = SystemClock.elapsedRealtime() - 1_000L
            first.listener.onLocationChanged(fix(sampledAtMs))
            assertEquals(DrivingState.MOVING, DrivingActionSignals.currentState())
            val latestHealth = LauncherEventBus.health.value
            replacement = Fixture(resetGlobalSamples = false)
            replacement.listener.onLocationChanged(fix(sampledAtMs - 500L).apply { speed = 0f })
            assertEquals(latestHealth, LauncherEventBus.health.value)
            assertEquals(DrivingState.MOVING, DrivingActionSignals.currentState())
        } finally {
            replacement?.close()
            first.close()
        }
    }

    @Test fun everyAcceptedGpsAdvancesHealthOrderEvenWhenMetadataIsUnchanged() = onMain {
        val fixture = Fixture()
        try {
            val nowMs = SystemClock.elapsedRealtime()
            LauncherEventBus.updateGps(fix(nowMs - 100L))
            LauncherEventBus.updateGps(fix(nowMs - 50L))
            val latest = LauncherEventBus.health.value
            assertEquals(nowMs - 50L, latest.lastGpsFixAtMs)
            LauncherEventBus.updateGps(fix(nowMs - 75L).apply { speed = 0f })
            assertEquals(latest, LauncherEventBus.health.value)
            assertEquals(DrivingState.MOVING, DrivingActionSignals.currentState())
        } finally { fixture.close() }
    }

    private inner class Fixture(
        registerGnss: (GnssStatus.Callback) -> Boolean = { false },
        onExpired: () -> Unit = {},
        resetGlobalSamples: Boolean = true,
    ) {
        private val context = instrumentation.targetContext.applicationContext
        private val prefsName = "gps-integrity-${UUID.randomUUID()}"
        private val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        @Suppress("UNCHECKED_CAST")
        private val health = LauncherEventBus.javaClass.getDeclaredField("_health").apply { isAccessible = true }
            .get(LauncherEventBus) as MutableStateFlow<LauncherEventBus.HealthState>
        private val savedHealth = health.value
        private val drivingGps = DrivingActionSignals.javaClass.getDeclaredField("gps").apply { isAccessible = true }
        private val savedDrivingGps = drivingGps.get(DrivingActionSignals)
        val speeds = mutableListOf<Int?>()
        val map = mutableListOf<Location>()
        val weather = mutableListOf<Location>()
        val statuses = mutableListOf<HomeGpsStatus>()
        val controller = HomeLocationStatusController(
            context, context.getSharedPreferences(prefsName, Context.MODE_PRIVATE), owner.lifecycleScope,
            isActivityDestroyed = { false }, updateGpsSpeed = { speeds += it },
            updateMapPosition = { map += it }, updateWeatherPosition = { weather += it },
            updateGnssQuality = {}, onFixExpired = onExpired,
            updateHomeGpsStatus = { statuses += it }, registerGnss = { _, callback, _ -> registerGnss(callback) },
        )
        private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener: LocationListener = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
            .getDeclaredConstructor(HomeLocationStatusController::class.java).apply { isAccessible = true }
            .newInstance(controller) as LocationListener

        init {
            if (resetGlobalSamples) {
                health.value = savedHealth.copy(lastGpsFixAtMs = 0L)
                drivingGps.set(DrivingActionSignals, null)
            }
            controller.javaClass.getDeclaredField("locationManager").apply { isAccessible = true }.set(controller, manager)
            controller.javaClass.getDeclaredField("locationListener").apply { isAccessible = true }.set(controller, listener)
        }

        fun registerGnss() = controller.javaClass.getDeclaredMethod("registrarEstadoGnss", LocationManager::class.java)
            .apply { isAccessible = true }.invoke(controller, manager)

        fun close() {
            controller.stopGpsForScreenStop()
            owner.lifecycleScope.cancel()
            health.value = savedHealth
            drivingGps.set(DrivingActionSignals, savedDrivingGps)
            context.deleteSharedPreferences(prefsName)
        }
    }

    private fun fix(sampledAtMs: Long) = Location("integrity-test").apply {
        latitude = 40.0
        longitude = -3.0
        accuracy = 5f
        speed = 10f
        elapsedRealtimeNanos = sampledAtMs * 1_000_000L
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)

    private fun active(callback: GnssStatus.Callback): Boolean = field(callback, "active") as Boolean

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
