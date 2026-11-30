package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.view.View
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionReading
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeCardFuelPanelTest {
    @Test
    fun safetyPanelAndRecordingFollowCardModeWithoutInterceptingSafeRoute() {
        val host = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        try {
            val binding = ActivityHomeCardBinding.inflate(host.get().layoutInflater)
            val controller = HomeCardDashboardController(binding, HomeViews(), {}, {}, {}, {}, {})
            var clicks = 0
            controller.setOnRecordingClick { clicks++ }
            controller.setSafetyMode(false)
            assertEquals(View.VISIBLE, binding.tachoViewCard.visibility)
            assertTrue(binding.rpmWidget.performClick())
            assertEquals(1, clicks)

            controller.setSafetyMode(true)
            assertEquals(View.VISIBLE, binding.safeRouteViewCard.visibility)
            assertEquals(View.GONE, binding.cardFuelPanel.visibility)
            assertFalse(binding.rpmWidget.isClickable)

            controller.setWazeFuelPanel(true)
            assertEquals(View.GONE, binding.safeRouteViewCard.visibility)
            assertEquals(View.VISIBLE, binding.cardFuelPanel.visibility)
            assertTrue(binding.rpmWidget.performClick())
            assertEquals(2, clicks)

            controller.setOnRecordingClick(null)
            assertFalse(binding.rpmWidget.isClickable)
            assertEquals(View.GONE, binding.cardRecordingStatus.visibility)
            controller.setWazeFuelPanel(false)
            assertEquals(View.VISIBLE, binding.safeRouteViewCard.visibility)
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun unavailableAndEstimatedReadingsRemainDistinguishable() {
        val host = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        try {
            val binding = ActivityHomeCardBinding.inflate(host.get().layoutInflater)
            val controller = HomeCardDashboardController(binding, HomeViews(), {}, {}, {}, {}, {})
            controller.renderVehicleReadings(CarTelemetryManager.UNKNOWN_INT, null, null)
            assertEquals("--", binding.cardFuelRange.text.toString())
            assertEquals("--", binding.cardFuelInstant.text.toString())
            assertEquals("--", binding.cardFuelAverage.text.toString())

            val source = ConsumptionSource.RAISE_PSA
            controller.renderVehicleReadings(420, InstantConsumptionReading(5.5f, source),
                AverageConsumptionReading(6f, source, estimated = true, historical = true, recordedAtMs = 1L))
            assertEquals("420 km", binding.cardFuelRange.text.toString())
            assertTrue(binding.cardFuelInstant.text.toString().startsWith("≈ "))
            assertTrue(binding.cardFuelAverage.text.toString().startsWith("≈ "))
            assertTrue(binding.cardFuelAverageLabel.text.toString().contains(host.get().getString(com.ruben.launcherruby.R.string.classic_average_historical)))
        } finally {
            host.pause().stop().destroy()
        }
    }
}
