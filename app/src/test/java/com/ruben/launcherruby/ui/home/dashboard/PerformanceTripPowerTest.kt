package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PerformanceTripPowerTest {
    @Test fun livePowerRevisionCutsTheTripWithoutWaitingForHomePause() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor.javaClass.getDeclaredField("_state")
            .apply { isAccessible = true }.get(null) as MutableStateFlow<McuState>
        val previous = power.value
        val trip = TripComputer()
        val presentation = HomePerformanceDashboardController(
            ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater), HomeViews(), trip)
        try {
            power.value = McuState()
            presentation.onTripTick(60, 1000L, 1000L)
            presentation.onTripTick(60, 2000L, 2000L)
            power.value = McuState(powerAwake = false, powerRevision = 1L)
            presentation.onTripTick(60, 2000L, 3000L)
            power.value = McuState(powerRevision = 1L)
            presentation.onTripTick(60, 4000L, 4000L)
            presentation.onTripTick(60, 5000L, 5000L)
            assertEquals(2000L, trip.elapsedMillis)
            // A complete OFF/ON can also happen between two ticks.
            power.value = McuState(powerRevision = 2L)
            presentation.onTripTick(60, 6000L, 6000L)
            assertEquals(2000L, trip.elapsedMillis)
        } finally {
            presentation.destroy()
            power.value = previous
            owner.pause().stop().destroy()
        }
    }
}
