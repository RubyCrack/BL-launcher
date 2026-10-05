package com.ruben.launcherruby.ui.home.dashboard

import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomePerformanceDashboardRenderingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class Fixture(val binding: ActivityHomePerformanceBinding) {
        val views = HomeViews()
        val trip = TripComputer()
        val controller = HomePerformanceDashboardController(binding, views, trip)
        init { controller.bindShell(); controller.bindTripReset() }
    }
    private fun fixture(): Fixture {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        return Fixture(ActivityHomePerformanceBinding.inflate(LayoutInflater.from(context)))
    }

    @Test fun shellPreservesDockAlbumConnectivitySafetyAndGaugeBindings() = instrumentation.runOnMainSync {
        val f = fixture()
        val b = f.binding
        assertSame(b.txtWeatherTimeCruise, f.views.txtClock)
        assertSame(b.txtVelocidadPerf, f.views.txtVelocidad)
        assertSame(b.albumArtCruise, f.views.imgAlbum)
        assertSame(b.cardAlbumCruise, f.views.albumCard)
        assertSame(b.bottomDock.btnProfile, f.views.btnProfile)
        assertSame(b.bottomDock.profileCell, f.views.btnProfileTouchTarget)
        assertSame(b.bottomDock.btnSettings, f.views.btnSettings)
        assertSame(b.animatedBackground, f.views.animatedBackground)
        assertSame(b.safeRouteViewPerformance, f.views.safeRouteViewPerformance)
        assertSame(b.gaugeTurbo, f.views.gaugeTurbo)
        assertSame(b.gaugeMap, f.views.gaugeMap)
        assertSame(b.root.findViewById<android.view.View>(R.id.iconGps), f.views.iconGps)
        assertSame(b.root.findViewById<android.view.View>(R.id.iconBluetooth), f.views.iconBluetooth)
        assertNull(f.views.musicAlbumBackdrop)
        assertNull(f.views.musicProgress)
        assertNull(f.views.musicProgressBlock)
        assertNull(f.views.musicProgressRing)
        assertNull(f.views.btnPlayPause)
        assertNull(f.views.txtNextTrack)
    }

    @Test fun dateThermalAndSweepKeepTheirExistingPresentation() = instrumentation.runOnMainSync {
        val f = fixture()
        f.controller.renderDate("lunes, 5 octubre")
        assertEquals("lunes, 5 octubre", f.binding.txtWeatherDateCruise.text.toString())
        for (hot in listOf(false, true)) {
            val text = if (hot) "HOT 84°C" else "NORMAL"
            f.controller.renderThermalStatus(text, hot)
            val color = Color.parseColor(if (hot) "#FFFF7043" else "#66FFFFFF")
            assertEquals(text, f.binding.txtThermalStatusPerf.text.toString())
            assertEquals(text, f.binding.txtThermalStatusCruise.text.toString())
            assertEquals(color, f.binding.txtThermalStatusPerf.currentTextColor)
            assertEquals(color, f.binding.txtThermalStatusCruise.currentTextColor)
        }
        f.controller.renderSweep(3200, null)
        assertEquals("3200", f.binding.txtRpmPerf.text.toString())
        assertEquals("--", f.binding.txtVelocidadPerf.text.toString())
        f.controller.invalidateSpeedCache()
        f.controller.onTelemetry(TelemetryUiState(rpmText = "1500", speedText = "42"))
        assertEquals("1500", f.binding.txtRpmPerf.text.toString())
        assertEquals("42", f.binding.txtVelocidadPerf.text.toString())
    }

    @Test fun tachoKeeps25msGateAndTripResetKeepsItsAction() = instrumentation.runOnMainSync {
        val f = fixture()
        val field = HomePerformanceDashboardController::class.java.getDeclaredField("lastTachoUpdateMs")
            .apply { isAccessible = true }
        f.controller.renderTacho(1000, 100L)
        f.controller.renderTacho(2000, 110L)
        assertEquals(100L, field.getLong(f.controller))
        f.controller.renderTacho(3000, 125L)
        assertEquals(125L, field.getLong(f.controller))
        f.trip.update(60, 1000L)
        f.trip.update(60, 2000L)
        assertTrue(f.trip.distanceKm > 0.0)
        f.binding.cruiseTripStripPerf.performClick()
        assertEquals(0.0, f.trip.distanceKm, 0.0)
        assertEquals(0L, f.trip.elapsedMillis)
    }
}
