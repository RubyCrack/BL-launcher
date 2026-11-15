package com.ruben.launcherruby.ui.home.dashboard

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.widget.TextView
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
        var consumption: com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading? = null
        val controller = HomePerformanceDashboardController(binding, views, trip, resolveConsumption = { consumption })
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
        assertSame(b.musicAlbumBackdropPerf, f.views.musicAlbumBackdrop)
        assertSame(b.cruiseMusicStripPerf, f.views.musicBackdropHost)
        assertSame(b.animatedBackground, f.views.animatedBackground)
        assertSame(b.musicAnimatedBackgroundPerf, f.views.musicAnimatedBackground)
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
        f.controller.onTelemetry(TelemetryUiState(rpmText = "1500", speed = 42))
        f.controller.renderSweep(3200, null)
        assertEquals("1500", f.binding.txtRpmPerf.text.toString())
        assertEquals("42", f.binding.txtVelocidadPerf.text.toString())
        f.controller.invalidateTelemetryCache()
        f.controller.onTelemetry(TelemetryUiState(rpmText = "1500", speed = 42))
        assertEquals("1500", f.binding.txtRpmPerf.text.toString())
        assertEquals("42", f.binding.txtVelocidadPerf.text.toString())
    }

    @Test fun repeatedTelemetryAndThermalTextDoNotWriteAgainButExternalChangesAreRestored() = instrumentation.runOnMainSync {
        val f = fixture()
        val state = TelemetryUiState(rpmText = "1800", speed = 42)
        f.controller.onTelemetry(state)
        f.controller.renderThermalStatus("NORMAL", false)
        f.controller.renderDate("lunes, 5 octubre")
        val rpmWrites = TextWrites(f.binding.txtRpmPerf)
        val thermalWrites = TextWrites(f.binding.txtThermalStatusPerf)
        val cruiseWrites = TextWrites(f.binding.txtThermalStatusCruise)
        val dateWrites = TextWrites(f.binding.txtWeatherDateCruise)
        repeat(20) {
            f.controller.onTelemetry(state)
            f.controller.renderThermalStatus("NORMAL", false)
            f.controller.renderDate("lunes, 5 octubre")
        }
        assertEquals(0, rpmWrites.count)
        assertEquals(0, thermalWrites.count)
        assertEquals(0, cruiseWrites.count)
        assertEquals(0, dateWrites.count)
        f.controller.renderSweep(3200, null)
        f.controller.onTelemetry(state)
        assertEquals("1800", f.binding.txtRpmPerf.text.toString())
        f.binding.txtThermalStatusPerf.text = "external"
        f.binding.txtThermalStatusPerf.setTextColor(Color.MAGENTA)
        f.controller.renderThermalStatus("NORMAL", false)
        assertEquals("NORMAL", f.binding.txtThermalStatusPerf.text.toString())
        assertEquals(Color.parseColor("#66FFFFFF"), f.binding.txtThermalStatusPerf.currentTextColor)
    }

    @Test fun canonicalConsumptionExpiresOnTripTickIndependentlyOfAverageConsumption() = instrumentation.runOnMainSync {
        val f = fixture()
        f.consumption = com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading(
            6f, com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource.TORQUE
        )
        val state = TelemetryUiState(avgConsumption = 99f)
        f.controller.renderTelemetry(state, 1_000L)
        f.controller.onTripTick(null, null, 1_000L)
        assertTrue(f.binding.txtInstConsPerf.text.toString().contains("6"))
        assertFalse(f.binding.txtInstConsPerf.text.toString().contains("99"))
        f.consumption = null
        f.controller.onTripTick(null, null, 7_000L)
        assertEquals("--", f.binding.txtInstConsPerf.text.toString())
    }

    private class TextWrites(view: TextView) : TextWatcher {
        var count = 0
        init { view.addTextChangedListener(this) }
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { this.count++ }
        override fun afterTextChanged(s: Editable?) {}
    }

    @Test fun tachoKeeps25msGateAndTripDataTapKeepsTotals() = instrumentation.runOnMainSync {
        val f = fixture()
        val field = HomePerformanceDashboardController::class.java.getDeclaredField("lastTachoUpdateMs")
            .apply { isAccessible = true }
        f.controller.renderTacho(1000, 100L)
        f.controller.renderTacho(2000, 110L)
        assertEquals(100L, field.getLong(f.controller))
        f.controller.renderTacho(3000, 125L)
        assertEquals(125L, field.getLong(f.controller))
        f.trip.tick(60, 1000L, 1000L)
        f.trip.tick(60, 2000L, 2000L)
        assertTrue(f.trip.distanceKm > 0.0)
        f.binding.cruiseTripStripPerf.performClick()
        assertTrue(f.trip.distanceKm > 0.0)
        assertEquals(1000L, f.trip.elapsedMillis)
    }

    @Test fun sweepRestorationBypassesThePreviousTelemetryThrottle() = instrumentation.runOnMainSync {
        val f = fixture()
        val reading = TelemetryUiState(rpm = 800, rpmText = "800", speed = 0)
        val target = f.binding.tachoViewPerformance.javaClass.getDeclaredField("rpmTarget")
            .apply { isAccessible = true }
        f.controller.renderTelemetry(reading, 100L)
        f.controller.renderSweep(8000, 240)
        assertEquals(5000f, target.getFloat(f.binding.tachoViewPerformance), 0f)
        f.controller.invalidateTelemetryCache()
        f.controller.renderTelemetry(reading, 110L)
        assertEquals(800f, target.getFloat(f.binding.tachoViewPerformance), 0f)
        f.controller.destroy()
    }
}
