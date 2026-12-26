package com.ruben.launcherruby.ui.home.map

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class HomeLocationStatusControllerTest {

    @Test
    fun networkCentersOnlyTheMapWhileTheOriginalGpsListenerRecovers() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = context.getSystemService(LocationManager::class.java)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(100))
        val health = healthFlow()
        val savedHealth = health.value
        health.value = savedHealth.copy(lastGpsFixAtMs = 0L)
        val approximate = mutableListOf<Location>()
        val real = mutableListOf<Location>()
        val weather = mutableListOf<Location>()
        val controller = HomeLocationStatusController(
            context, context.getSharedPreferences("loc-recovery", Context.MODE_PRIVATE),
            { false }, {}, real::add, weather::add, {}, {},
            registerGnss = { _, _, _ -> false },
            sendAgpsCommand = { _, _ -> },
            centerMapOnApproximateLocation = approximate::add
        )
        fun field(name: String) = controller.javaClass.getDeclaredField(name).apply { isAccessible = true }
        fun fix(provider: String) = Location(provider).apply {
            latitude = 40.4
            longitude = -3.7
            accuracy = if (provider == LocationManager.GPS_PROVIDER) 5f else 500f
            speed = 10f
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }

        try {
            controller.startGps()
            val gps = field("locationListener").get(controller) as LocationListener
            assertNull(field("networkFallbackListener").get(controller))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
            val fallback = field("networkFallbackListener").get(controller) as LocationListener
            val networkFix = fix(LocationManager.NETWORK_PROVIDER)
            fallback.onLocationChanged(networkFix)
            assertEquals(listOf(networkFix), approximate)
            assertTrue(real.isEmpty())
            assertTrue(weather.isEmpty())
            assertEquals(-1, controller.speedSnapshot.speedKmh)
            assertEquals(0L, health.value.lastGpsFixAtMs)

            assertSame(gps, field("locationListener").get(controller))
            val gpsFix = fix(LocationManager.GPS_PROVIDER)
            gps.onLocationChanged(gpsFix)
            assertEquals(listOf(gpsFix), real)
            assertEquals(listOf(gpsFix), weather)
            assertEquals(36, controller.speedSnapshot.speedKmh)
            assertNull(field("networkFallbackListener").get(controller))
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            fallback.onLocationChanged(fix(LocationManager.NETWORK_PROVIDER))
            assertEquals(listOf(networkFix), approximate)
        } finally {
            controller.detach()
            health.value = savedHealth
        }
    }

    @Test
    fun fixExpiryClearsGnssQualityAndLastGnssSignal() {
        val context = RuntimeEnvironment.getApplication()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(100))
        val health = healthFlow()
        val savedHealth = health.value
        health.value = savedHealth.copy(lastGpsFixAtMs = 0L)
        val qualities = mutableListOf<GnssFixQuality?>()
        val signals = mutableListOf<GnssSignalSnapshot>()
        val controller = HomeLocationStatusController(
            context = context,
            prefs = context.getSharedPreferences("loc-expiry-${UUID.randomUUID()}", Context.MODE_PRIVATE),
            isActivityDestroyed = { false },
            updateGpsSpeed = {},
            updateMapPosition = {},
            updateWeatherPosition = {},
            updateGnssQuality = { qualities += it },
            onFixExpired = {},
            updateGnssSignal = { signals += it },
            registerGnss = { _, _, _ -> false },
            sendAgpsCommand = { _, _ -> }
        )
        try {
            val listener = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
                .getDeclaredConstructor(HomeLocationStatusController::class.java)
                .apply { isAccessible = true }
                .newInstance(controller) as LocationListener
            HomeLocationStatusController::class.java.getDeclaredField("locationListener")
                .apply { isAccessible = true }.set(controller, listener)
            HomeLocationStatusController::class.java.getDeclaredField("lastGnssSignal")
                .apply { isAccessible = true }
                .set(controller, GnssSignalSnapshot(GnssFixQuality.LOCKED, satellitesUsedInFix = 8, maxCn0DbHz = 38f))

            listener.onLocationChanged(Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 40.4
                longitude = -3.7
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtime() * 1_000_000L
            })

            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))

            assertNull(controller.gnssQuality)
            assertEquals(listOf<GnssFixQuality?>(null), qualities)
            assertEquals(GnssSignalSnapshot(), signals.last())
        } finally {
            controller.detach()
            health.value = savedHealth
        }
    }

    @Test
    fun agpsReinjectsAfterStrWakeAndAfterStaleExpiryWhileSuppressingSameSessionDuplicates() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(locationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(100))

        val health = healthFlow()
        val savedHealth = health.value
        health.value = savedHealth.copy(lastGpsFixAtMs = 0L)

        val mcuState = mcuStateFlow()
        val savedMcu = mcuState.value
        mcuState.value = McuState(accActive = true, powerAwake = true, powerRevision = 1L)

        val commands = CopyOnWriteArrayList<String>()
        var injectionLatch = CountDownLatch(2)
        val controller = HomeLocationStatusController(
            context = context,
            prefs = context.getSharedPreferences("loc-agps-${UUID.randomUUID()}", Context.MODE_PRIVATE),
            isActivityDestroyed = { false },
            updateGpsSpeed = {},
            updateMapPosition = {},
            updateWeatherPosition = {},
            updateGnssQuality = {},
            onFixExpired = {},
            registerGnss = { _, _, _ -> false },
            sendAgpsCommand = { _, cmd ->
                commands += cmd
                injectionLatch.countDown()
            }
        )
        val agpsJobField = HomeLocationStatusController::class.java.getDeclaredField("agpsJob")
            .apply { isAccessible = true }
        val listenerField = HomeLocationStatusController::class.java.getDeclaredField("locationListener")
            .apply { isAccessible = true }

        try {
            // 1. Cold start (lastGpsFixAtMs == 0L) injects A-GPS once.
            controller.startGps()
            assertTrue(injectionLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("force_xtra_injection", "force_time_injection"), commands)

            // 2. Receive a live fix and resume without sleep/expiry -> must NOT launch new injection.
            val listener = listenerField.get(controller) as LocationListener
            listener.onLocationChanged(Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 40.4
                longitude = -3.7
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtime() * 1_000_000L
            })
            commands.clear()
            controller.stopGpsForScreenStop()
            val clearedJob = agpsJobField.get(controller)
            controller.startGps()
            assertSame(clearedJob, agpsJobField.get(controller))
            assertEquals(emptyList<String>(), commands)

            // 3. STR ACC_OFF -> ACC_ON increments powerRevision -> must re-inject on startGps.
            mcuState.value = JancarMcuEventMonitor.reduceMcuIntent(
                mcuState.value,
                Intent("com.jancar.services.action.acc").putExtra("acc", 0)
            ).state
            mcuState.value = JancarMcuEventMonitor.reduceMcuIntent(
                mcuState.value,
                Intent("com.jancar.services.action.acc").putExtra("acc", 1)
            ).state
            injectionLatch = CountDownLatch(2)
            controller.stopGpsForScreenStop()
            controller.startGps()
            assertTrue(injectionLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("force_xtra_injection", "force_time_injection"), commands)

            // 4. Fix expiry marks session stale -> next startGps re-injects.
            commands.clear()
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            val activeListener = listenerField.get(controller) as LocationListener
            activeListener.onLocationChanged(Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 40.4
                longitude = -3.7
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtime() * 1_000_000L
            })
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
            injectionLatch = CountDownLatch(2)
            controller.stopGpsForScreenStop()
            controller.startGps()
            assertTrue(injectionLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("force_xtra_injection", "force_time_injection"), commands)
        } finally {
            controller.detach()
            health.value = savedHealth
            mcuState.value = savedMcu
        }
    }

    @Test
    fun disablingGpsProviderClearsGnssSignalAndUnregistersGnssCallback() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(locationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)

        val mcuState = mcuStateFlow()
        val savedMcu = mcuState.value
        mcuState.value = McuState(accActive = true, powerAwake = true, powerRevision = 1L)

        val qualities = mutableListOf<GnssFixQuality?>()
        val signals = mutableListOf<GnssSignalSnapshot>()
        val unregisteredCallbacks = CountDownLatch(1)
        val controller = HomeLocationStatusController(
            context = context,
            prefs = context.getSharedPreferences("loc-provider-off-${UUID.randomUUID()}", Context.MODE_PRIVATE),
            isActivityDestroyed = { false },
            updateGpsSpeed = {},
            updateMapPosition = {},
            updateWeatherPosition = {},
            updateGnssQuality = { qualities += it },
            onFixExpired = {},
            updateGnssSignal = { signals += it },
            registerGnss = { _, _, _ -> true },
            sendAgpsCommand = { _, _ -> },
            releaseGpsResources = { _, _, callback ->
                if (callback != null) unregisteredCallbacks.countDown()
            }
        )
        try {
            controller.startGps()
            HomeLocationStatusController::class.java.getDeclaredField("lastGnssSignal")
                .apply { isAccessible = true }
                .set(controller, GnssSignalSnapshot(GnssFixQuality.LOCKED, satellitesUsedInFix = 9, maxCn0DbHz = 40f))

            shadowOf(locationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
            context.sendBroadcast(Intent(LocationManager.PROVIDERS_CHANGED_ACTION))
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(unregisteredCallbacks.await(3, TimeUnit.SECONDS))
            assertNull(controller.gnssQuality)
            assertEquals(null, qualities.last())
            assertEquals(GnssSignalSnapshot(), signals.last())
        } finally {
            controller.detach()
            mcuState.value = savedMcu
        }
    }

    @Test
    fun isFixStillFreshValidatesGateAndGuardsProviderQuirksAndPausePreservesExpiryTimer() {
        val context = RuntimeEnvironment.getApplication()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(100))
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(locationManager).setLocationEnabled(true)
        shadowOf(locationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val prefs = context.getSharedPreferences("loc-fresh-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, true).commit()

        var expiredCount = 0
        val controller = HomeLocationStatusController(
            context = context,
            prefs = prefs,
            isActivityDestroyed = { false },
            updateGpsSpeed = {},
            updateMapPosition = {},
            updateWeatherPosition = {},
            updateGnssQuality = {},
            onFixExpired = { expiredCount++ },
            updateGnssSignal = {},
            sendAgpsCommand = { _, _ -> }
        )
        try {
            val fresh = android.location.Location(LocationManager.GPS_PROVIDER).apply {
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            }
            assertTrue(controller.isFixStillFresh(fresh))
            assertFalse(controller.isFixStillFresh(android.location.Location(null as String?).apply {
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            }))
            assertFalse(controller.isFixStillFresh(android.location.Location("unknown_oem_provider").apply {
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            }))
            assertFalse(controller.isFixStillFresh(android.location.Location(LocationManager.GPS_PROVIDER).apply {
                elapsedRealtimeNanos = (android.os.SystemClock.elapsedRealtime() - 16_000L).coerceAtLeast(1L) * 1_000_000L
            }))
            assertFalse(controller.isFixStillFresh(android.location.Location(LocationManager.GPS_PROVIDER).apply {
                elapsedRealtimeNanos = (android.os.SystemClock.elapsedRealtime() + 5_000L) * 1_000_000L
            }))
            prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, false).commit()
            assertFalse(controller.isFixStillFresh(fresh))
            prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, true).commit()
            shadowOf(locationManager).setLocationEnabled(false)
            assertFalse(controller.isFixStillFresh(fresh))
            shadowOf(locationManager).setLocationEnabled(true)
            shadowOf(context).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            assertFalse(controller.isFixStillFresh(fresh))
            shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

            val onFresh = HomeLocationStatusController::class.java
                .getDeclaredMethod("onFreshLocationFix", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
            onFresh.invoke(controller, android.os.SystemClock.elapsedRealtime())
            controller.stopGpsForScreenStop(keepLastFix = true)
            assertEquals(0, expiredCount)
            controller.startGps()
            assertEquals(0, expiredCount)
            shadowOf(Looper.getMainLooper()).idleFor(15_002L, TimeUnit.MILLISECONDS)
            assertEquals(1, expiredCount)

            onFresh.invoke(controller, android.os.SystemClock.elapsedRealtime())
            controller.stopGpsForScreenStop(keepLastFix = true)
            shadowOf(locationManager).setLocationEnabled(false)
            assertFalse(locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            assertFalse(locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
            controller.startGps()
            assertEquals(2, expiredCount)
            shadowOf(Looper.getMainLooper()).idleFor(15_002L, TimeUnit.MILLISECONDS)
            assertEquals(2, expiredCount)
        } finally {
            controller.detach()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun healthFlow(): MutableStateFlow<LauncherEventBus.HealthState> =
        LauncherEventBus.javaClass.getDeclaredField("_health")
            .apply { isAccessible = true }.get(LauncherEventBus) as MutableStateFlow<LauncherEventBus.HealthState>

    @Suppress("UNCHECKED_CAST")
    private fun mcuStateFlow(): MutableStateFlow<McuState> =
        JancarMcuEventMonitor.javaClass.getDeclaredField("_state")
            .apply { isAccessible = true }.get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
}
