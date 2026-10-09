package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.home.dashboard.HomeSpeedSourceCoordinator
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeGpsSpeedRuntimeTest {
    @Test fun expiryDropsGpsSpeedAndItsCachedFallbackWithoutRegisteringHardware() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
            }
            val speeds = HomeSpeedSourceCoordinator()
            var published: Int? = null
            val controller = HomeLocationStatusController(
                context, context.getSharedPreferences("home-gps-speed-test", Context.MODE_PRIVATE),
                owner.lifecycleScope, { false },
                updateGpsSpeed = { published = it; speeds.onGps(it) },
                updateMapPosition = {}, updateWeatherPosition = {}, updateGnssQuality = {}, onFixExpired = {}
            )
            try {
                val listenerType = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
                val listener = listenerType.getDeclaredConstructor(HomeLocationStatusController::class.java)
                    .apply { isAccessible = true }.newInstance(controller) as LocationListener
                val location = Location("gps").apply {
                    speed = 13.888889f
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }
                listener.onLocationChanged(location)
                assertEquals(50, published)
                assertEquals(50, controller.speedSnapshot.speedKmh)
                speeds.onTelemetry(60)
                val expiry = HomeLocationStatusController::class.java.getDeclaredField("gpsFixExpiryRunnable")
                    .apply { isAccessible = true }.get(controller) as Runnable
                val handler = HomeLocationStatusController::class.java.getDeclaredField("statusHandler")
                    .apply { isAccessible = true }.get(controller) as android.os.Handler
                handler.removeCallbacks(expiry)
                expiry.run()
                assertNull(published)
                assertEquals(-1, controller.speedSnapshot.speedKmh)
                assertNull(speeds.onTelemetry(null).speedKmh)
                location.removeSpeed()
                listener.onLocationChanged(location)
                assertNull(published)
            } finally {
                controller.stopGps()
                owner.lifecycleScope.cancel()
            }
        }
    }
}
