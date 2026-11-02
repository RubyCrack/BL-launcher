package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.content.DialogInterface
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PerformanceTripInteractionTest {
    private fun withTrip(test: (ActivityHomePerformanceBinding, TripComputer, HomePerformanceDashboardController) -> Unit) {
        val host = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(host.get().layoutInflater)
        host.get().setContentView(binding.root)
        binding.cruiseTripStripPerf.visibility = View.VISIBLE
        val trip = TripComputer()
        for (second in 1L..61L) trip.tick(60, second * 1000L, second * 1000L)
        val controller = HomePerformanceDashboardController(binding, HomeViews(), trip)
        controller.bindShell()
        controller.bindTripReset()
        try { test(binding, trip, controller) }
        finally {
            controller.destroy()
            host.pause().stop().destroy()
        }
    }

    @Test fun unitsChangeLabelsAndFiguresWithoutChangingTripTotals() = withTrip { binding, trip, controller ->
        val distance = trip.distanceKm
        val elapsed = trip.elapsedMillis
        controller.setSpeedUnit(true)
        assertEquals("1.0", binding.txtTripDistPerf.text.toString())
        assertEquals("60", binding.txtTripAvgSpeedPerf.text.toString())
        controller.setSpeedUnit(false)
        assertEquals("0.6", binding.txtTripDistPerf.text.toString())
        assertEquals("37", binding.txtTripAvgSpeedPerf.text.toString())
        assertEquals("DIST · mi", binding.txtTripDistanceUnitPerf.text.toString())
        assertEquals("MEDIA · mph", binding.txtTripAvgUnitPerf.text.toString())
        controller.setSpeedUnit(true)
        assertEquals("1.0", binding.txtTripDistPerf.text.toString())
        assertEquals("DIST · km", binding.txtTripDistanceUnitPerf.text.toString())
        assertEquals("MEDIA · km/h", binding.txtTripAvgUnitPerf.text.toString())
        assertEquals(distance, trip.distanceKm, 0.0)
        assertEquals(elapsed, trip.elapsedMillis)
    }

    @Test fun onlyConfirmingExplicitResetClearsTotals() = withTrip { binding, trip, controller ->
        val distance = trip.distanceKm
        binding.cruiseTripStripPerf.performClick()
        assertEquals(distance, trip.distanceKm, 0.0)
        binding.btnResetTripPerf.performClick()
        val cancelled = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(cancelled.isShowing)
        assertEquals(distance, trip.distanceKm, 0.0)
        cancelled.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(distance, trip.distanceKm, 0.0)
        binding.btnResetTripPerf.performClick()
        val confirmed = ShadowDialog.getLatestDialog() as AlertDialog
        confirmed.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0.0, trip.distanceKm, 0.0)
        assertEquals(0L, trip.elapsedMillis)
        assertEquals("0.0", binding.txtTripDistPerf.text.toString())
        assertEquals("--", binding.txtTripAvgSpeedPerf.text.toString())
        assertEquals("0:00", binding.txtTripTimePerf.text.toString())
        controller.pause()
    }

    @Test fun leavingDashboardDismissesConfirmationWithoutReset() = withTrip { binding, trip, controller ->
        val distance = trip.distanceKm
        binding.btnResetTripPerf.performClick()
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        controller.pause()
        assertFalse(dialog.isShowing)
        assertEquals(distance, trip.distanceKm, 0.0)
    }
}
