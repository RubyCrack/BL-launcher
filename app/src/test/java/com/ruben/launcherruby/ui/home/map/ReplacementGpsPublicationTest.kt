package com.ruben.launcherruby.ui.home.map

import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.os.SystemClock
import com.ruben.launcherruby.core.events.LauncherEventBus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ReplacementGpsPublicationTest {
    @Test fun callbackOlderThanGlobalFixMustNotReachMapOrWeather() {
        val context = RuntimeEnvironment.getApplication()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
        @Suppress("UNCHECKED_CAST")
        val health = LauncherEventBus.javaClass.getDeclaredField("_health").apply { isAccessible = true }
            .get(LauncherEventBus) as MutableStateFlow<LauncherEventBus.HealthState>
        val saved = health.value
        val drivingField = com.ruben.launcherruby.core.safety.DrivingActionSignals.javaClass.getDeclaredField("gps")
            .apply { isAccessible = true }
        val savedDriving = drivingField.get(com.ruben.launcherruby.core.safety.DrivingActionSignals)
        val positions = mutableListOf<Location>()
        val weather = mutableListOf<Location>()
        val controller = HomeLocationStatusController(context, context.getSharedPreferences("map-audit", Context.MODE_PRIVATE),
            isActivityDestroyed = { false }, updateGpsSpeed = {}, updateMapPosition = { positions += it },
            updateWeatherPosition = { weather += it }, updateGnssQuality = {}, onFixExpired = {})
        val now = SystemClock.elapsedRealtime()
        health.value = saved.copy(lastGpsFixAtMs = now - 100, lastGpsSpeedKmh = 36)
        val expectedHealth = health.value
        val listener = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
            .getDeclaredConstructor(HomeLocationStatusController::class.java).apply { isAccessible = true }
            .newInstance(controller) as LocationListener
        try {
            listener.onLocationChanged(Location("gps").apply {
                latitude = 41.0; longitude = 2.0; accuracy = 5f; speed = 0f
                elapsedRealtimeNanos = (now - 600) * 1_000_000L
            })
            assertEquals(expectedHealth, health.value)
            assertTrue("A globally rejected old callback must not publish a map position", positions.isEmpty())
            assertTrue(weather.isEmpty())
            listener.onLocationChanged(Location("gps").apply {
                latitude = 40.0; longitude = -3.0; accuracy = 5f; speed = 10f
                elapsedRealtimeNanos = (now - 50) * 1_000_000L
            })
            assertEquals(now - 50, health.value.lastGpsFixAtMs)
            assertEquals(1, positions.size)
            assertEquals(40.0, positions.single().latitude, 0.0)
            assertEquals(1, weather.size)
        } finally {
            controller.stopGpsForScreenStop()
            health.value = saved
            drivingField.set(com.ruben.launcherruby.core.safety.DrivingActionSignals, savedDriving)
            context.deleteSharedPreferences("map-audit")
        }
    }
}
