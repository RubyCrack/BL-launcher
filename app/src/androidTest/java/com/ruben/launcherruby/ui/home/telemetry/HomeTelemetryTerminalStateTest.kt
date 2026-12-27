package com.ruben.launcherruby.ui.home.telemetry

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.FusionTickerScheduler
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HomeTelemetryTerminalStateTest {
    @Test fun detachPublishesInactiveBeforeDroppingTheHomeSurface() = exercise(failTicker = false)
    @Test fun tickerCleanupFailureStillPublishesInactiveAndDetachesLocation() = exercise(failTicker = true)

    private fun exercise(failTicker: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val prefs = context.getSharedPreferences("terminal-gps-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        try {
            instrumentation.runOnMainSync {
                val owner = object : LifecycleOwner {
                    override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.STARTED }
                }
                owner.lifecycleScope
                val initialObservers = owner.lifecycle.observerCount
                val home = HomeActivity()
                val coordinator = HomeTelemetryCoordinator()
                val statuses = mutableListOf<HomeGpsStatus>()
                val output = HomeTelemetryCoordinator.Output(onGpsStatusChanged = { status ->
                    assertSame("Final GPS status lost its Home surface", home, field(coordinator, "activity"))
                    statuses += status
                })
                coordinator.attach(home, output)
                val location = HomeLocationStatusController(
                    context, prefs,
                    isActivityDestroyed = { field(coordinator, "activity") == null },
                    updateGpsSpeed = {}, updateMapPosition = {}, updateWeatherPosition = {},
                    updateGnssQuality = {}, onFixExpired = {},
                    updateHomeGpsStatus = { status ->
                        (field(coordinator, "output") as? HomeTelemetryCoordinator.Output)
                            ?.onGpsStatusChanged?.invoke(status)
                    }
                )
                val icons = HomeStatusIconsController(
                    context, prefs, owner,
                    isActivityDestroyed = { field(coordinator, "activity") == null }, gpsQuality = { location.gnssQuality }
                )
                setField(coordinator, "statusIconsController", icons)
                val failure = IllegalStateException("Injected ticker cancellation failure")
                var tickerRemovals = 0
                val fusion = HomeMapFusionController(
                    isFusionEnabled = { true }, vehicleSpeedSample = { null },
                    applyRealLocation = {}, applyPredictedLocation = {},
                    ticker = object : FusionTickerScheduler {
                        override fun postDelayed(task: Runnable, delayMs: Long) = Unit
                        override fun removeCallbacks(task: Runnable) {
                            tickerRemovals++
                            if (failTicker) throw failure
                        }
                    }, elapsedRealtimeMs = { 1_000L }
                )
                fusion.start()
                fusion.onGpsLocation(Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = 40.0
                    longitude = -3.7
                    accuracy = 5f
                    speed = 10f
                    bearing = 0f
                    elapsedRealtimeNanos = 1_000_000_000L
                })
                val observers = listOf(Job(), Job(), Job())
                try {
                    icons.bindIcons(ImageView(context), ImageView(context))
                    assertEquals(initialObservers + 1, owner.lifecycle.observerCount)
                    setField(location, "lastHomeGpsStatus", HomeGpsStatus.WAITING)
                    setField(coordinator, "locationController", location)
                    setField(coordinator, "fusionController", fusion)
                    listOf("telemetryObserver", "mcuObserver", "radarObserver").zip(observers)
                        .forEach { (name, job) -> setField(coordinator, name, job) }
                    if (failTicker) {
                        assertSame(failure, assertThrows(IllegalStateException::class.java) { coordinator.detach() })
                    } else coordinator.detach()
                    assertEquals(listOf(HomeGpsStatus.INACTIVE), statuses)
                    assertEquals(HomeGpsStatus.INACTIVE, field(location, "lastHomeGpsStatus"))
                    assertEquals(1, tickerRemovals)
                    observers.forEach { assertTrue(it.isCancelled) }
                    listOf("activity", "output", "telemetryObserver", "mcuObserver", "radarObserver",
                        "radarRuntimeController", "locationController", "statusIconsController", "fusionController",
                        "budgetController", "safetyController").forEach {
                        assertNull("Telemetry kept $it", field(coordinator, it))
                    }
                    listOf("locationListener", "gnssCallback", "providersChangedReceiver", "gpsFixExpiryRunnable"
                    ).forEach { assertNull("Location kept $it", field(location, it)) }
                    listOf("iconGps", "iconBluetooth", "lifecycleOwner", "statusIconJob", "onStatusIconsSampled")
                        .forEach { assertNull("Icons kept $it", field(icons, it)) }
                    assertEquals(initialObservers, owner.lifecycle.observerCount)
                    coordinator.detach()
                    assertEquals(1, tickerRemovals)
                    assertEquals(listOf(HomeGpsStatus.INACTIVE), statuses)
                } finally {
                    try { coordinator.detach() } finally {
                        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                        owner.lifecycleScope.cancel()
                    }
                }
            }
        } finally { prefs.edit().clear().commit() }
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)
    private fun setField(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.set(target, value)
}
