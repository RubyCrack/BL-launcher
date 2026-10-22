package com.ruben.launcherruby.ui.home.telemetry

import android.content.Context
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeTelemetryCoordinatorRuntimeTest {
    @Test fun retainedCoordinatorDetachesRealLocationViewsAndLifecycleObserver() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.STARTED }
            }
            owner.lifecycleScope // Establish the shared scope's own observer before measuring.
            val initialObservers = owner.lifecycle.observerCount
            val home = HomeActivity()
            val coordinator = HomeTelemetryCoordinator().apply { attach(home) }
            var terminalSpeedUpdates = 0
            val location = HomeLocationStatusController(
                context, context.getSharedPreferences("telemetry-detach-test", Context.MODE_PRIVATE),
                isActivityDestroyed = { field(coordinator, "activity") == null },
                updateGpsSpeed = { if (field(coordinator, "activity") != null) terminalSpeedUpdates++ },
                updateMapPosition = {}, updateWeatherPosition = {}, updateGnssQuality = {}, onFixExpired = {}
            )
            val icons = HomeStatusIconsController(
                context, context.getSharedPreferences("telemetry-detach-test", Context.MODE_PRIVATE), owner,
                isActivityDestroyed = { field(coordinator, "activity") == null }, gpsQuality = { location.gnssQuality }
            )
            coordinator.javaClass.getDeclaredField("statusIconsController").apply { isAccessible = true }
                .set(coordinator, icons)
            try {
                icons.bindIcons(ImageView(context), ImageView(context))
                assertEquals(initialObservers + 1, owner.lifecycle.observerCount)
                coordinator.javaClass.getDeclaredField("locationController").apply { isAccessible = true }
                    .set(coordinator, location)

                coordinator.detach()
                assertNull(field(coordinator, "activity"))
                assertNull(field(coordinator, "locationController"))
                assertNull(field(coordinator, "statusIconsController"))
                listOf("iconGps", "iconBluetooth", "lifecycleOwner", "statusIconJob", "onStatusIconsSampled")
                    .forEach { assertNull(it, field(icons, it)) }
                listOf("locationListener", "gnssCallback", "providersChangedReceiver", "gpsFixExpiryRunnable"
                ).forEach { assertNull(it, field(location, it)) }
                assertEquals(initialObservers, owner.lifecycle.observerCount)
                assertEquals("Detach must publish the final GPS speed before dropping Home", 1, terminalSpeedUpdates)
                coordinator.detach()
                assertEquals("Repeated detach must not publish again", 1, terminalSpeedUpdates)
            } finally {
                coordinator.detach()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                owner.lifecycleScope.cancel()
            }
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
