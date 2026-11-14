package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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
class DashboardHotPathRegressionTest {

    @Test
    fun performanceTelemetryTicksDoNotReformatTripFigures() {
        val host = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(host.get().layoutInflater)
        val trip = TripComputer()
        for (second in 1L..61L) trip.tick(60, second * 1000L, second * 1000L)
        val controller = HomePerformanceDashboardController(binding, HomeViews(), trip)
        try {
            controller.bindShell()
            assertEquals("1.0", binding.txtTripDistPerf.text.toString())
            assertEquals("DIST · km", binding.txtTripDistanceUnitPerf.text.toString())

            for (second in 62L..121L) trip.tick(60, second * 1000L, second * 1000L)
            repeat(20) { controller.renderTelemetry(TelemetryUiState(), 200_000L + it * 50L) }
            assertEquals("Trip belongs to the 1 Hz tick, not CAN ticks",
                "1.0", binding.txtTripDistPerf.text.toString())

            controller.invalidateTelemetryCache()
            assertEquals("2.0", binding.txtTripDistPerf.text.toString())
        } finally {
            controller.destroy()
            host.pause().stop().destroy()
        }
    }

    @Test
    fun classicVehicleReadingsSkipIdenticalSecondsUntilInvalidated() {
        val host = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val scope = CoroutineScope(Job())
        val binding = ActivityHomeBinding.inflate(host.get().layoutInflater)
        val controller = HomeClassicDashboardController(host.get(), scope, binding, HomeViews()) {}
        try {
            controller.renderVehicleReadings(120, null, null)
            val rendered = binding.txtClassicRange.text.toString()
            binding.txtClassicRange.text = "sentinel"
            controller.renderVehicleReadings(120, null, null)
            assertEquals("sentinel", binding.txtClassicRange.text.toString())

            controller.invalidateTelemetryCache()
            controller.renderVehicleReadings(120, null, null)
            assertEquals(rendered, binding.txtClassicRange.text.toString())
        } finally {
            controller.destroy()
            scope.cancel()
            host.pause().stop().destroy()
        }
    }

    @Test
    fun cruisePanelUnbindReleasesEveryMusicListener() {
        val host = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(host.get().layoutInflater)
        val panel = HomeCruisePanelController(binding, mockk<MusicManager>(relaxed = true))
        val buttons = listOf(binding.cruiseMusicStripPerf, binding.btnPrevCruise, binding.btnNextCruise,
            binding.btnShuffleCruise, binding.btnRepeatCruise)
        try {
            panel.bind()
            assertTrue(buttons.all { it.hasOnClickListeners() })
            panel.unbind()
            assertFalse(buttons.any { it.hasOnClickListeners() })
            assertFalse(binding.txtTitleCruise.isSelected)
        } finally {
            host.pause().stop().destroy()
        }
    }
}
