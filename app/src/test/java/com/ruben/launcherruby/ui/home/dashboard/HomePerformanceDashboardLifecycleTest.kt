package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.view.View
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.hardware.obd.C4FapFormat
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.ObdDashboardReading
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.home.telemetry.HomeThermalBudgetController
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomePerformanceDashboardLifecycleTest {
    @Test fun obdRpmTakesPriorityAndPauseRestoresVehicleTelemetry() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        try {
            presentation.bindShell()
            presentation.onGpsSpeed(35)
            presentation.renderTelemetry(TelemetryUiState(rpm = 900, rpmText = "900", speed = 0), 0L)
            presentation.onObdReading(ObdDashboardReading(rpm = 0, mapKpa = 190, barometricKpa = 100))
            assertEquals("--", binding.txtRpmPerf.text.toString())
            assertEquals("0.9 bar", binding.txtBoostPerf.text.toString())
            assertEquals("35", binding.txtVelocidadPerf.text.toString())
            presentation.onC4FapReading(C4FapReading(true, 100, 400, 1.234, 13, 26, 66051,
                1_700_000_000_000, C4FapFormat.BR2_C0_PROVISIONAL))
            assertEquals("ACTIVA", binding.txtFapRegenPerf.text.toString())
            assertEquals("100", binding.txtFapLastRegenPerf.text.toString())
            assertTrue(binding.txtFapRegenLabelPerf.text.startsWith("REGEN FAP (PROV.)"))

            presentation.pause()
            assertEquals("900", binding.txtRpmPerf.text.toString())
            assertEquals("-- bar", binding.txtBoostPerf.text.toString())
            assertEquals("--", binding.txtFapLastRegenPerf.text.toString())
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun bindingWhileHotAndLaterWarmUpdateReachEveryInstrument() {
        val previous = LauncherEventBus.health.value
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().visible()
        val activity = owner.get()
        val binding = ActivityHomePerformanceBinding.inflate(activity.layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        val instruments = listOf(binding.tachoViewPerformance, binding.gaugeTurbo, binding.gaugeCoolant,
            binding.gaugeLoad, binding.gaugeIntake, binding.gaugeVoltage, binding.gaugeOil,
            binding.gaugeThrottle, binding.gaugeMap)
        fun interval(view: View): Any? {
            val scheduler = view.javaClass.getDeclaredField("frameScheduler").apply { isAccessible = true }.get(view)
            return scheduler.javaClass.getDeclaredField("intervalMs").apply { isAccessible = true }.get(scheduler)
        }
        try {
            LauncherEventBus.updateThermal(ThermalLevel.HOT, 90)
            presentation.bindShell()
            instruments.forEach { assertNull(interval(it)) }
            presentation.setThermalLevel(ThermalLevel.WARM)
            instruments.forEach { assertEquals(50L, interval(it)) }
            presentation.pause()
            presentation.setThermalLevel(ThermalLevel.NORMAL)
            instruments.forEach {
                assertEquals(33L, interval(it))
                assertFalse(it.javaClass.getDeclaredField("motionActive").apply { isAccessible = true }.getBoolean(it))
            }
        } finally {
            presentation.destroy()
            LauncherEventBus.updateThermal(previous.thermalLevel, previous.thermalTempC)
            owner.pause().stop().destroy()
        }
    }

    @Test fun pauseResumeAndDestroyControlTachoMotionWhileWindowRemainsVisible() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().visible()
        val activity = owner.get()
        val binding = ActivityHomePerformanceBinding.inflate(activity.layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        activity.setContentView(binding.root)
        binding.root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        binding.root.layout(0, 0, 1024, 600)
        assertTrue(binding.tachoViewPerformance.isAttachedToWindow)
        assertTrue(binding.tachoViewPerformance.isShown)
        val motion = binding.tachoViewPerformance.javaClass.getDeclaredField("motionActive").apply { isAccessible = true }
        try {
            presentation.bindShell()
            presentation.start()
            presentation.resume()
            assertTrue(motion.getBoolean(binding.tachoViewPerformance))
            presentation.pause()
            assertFalse("Performance pause must revoke motion instead of relying only on window invisibility",
                motion.getBoolean(binding.tachoViewPerformance))
            assertTrue(binding.tachoViewPerformance.isShown)
            presentation.resume()
            assertTrue(motion.getBoolean(binding.tachoViewPerformance))
            presentation.destroy()
            assertFalse(motion.getBoolean(binding.tachoViewPerformance))
            presentation.applyVisualEffects(neon = false, metal = false)
            assertFalse(binding.tachoViewPerformance.isNeonGlowEnabled)
            assertFalse(binding.gaugeTurbo.isMetalGlowEnabled)
            presentation.applyVisualEffects(neon = true, metal = true)
            assertTrue(binding.tachoViewPerformance.isNeonGlowEnabled)
            assertTrue(binding.gaugeTurbo.isMetalGlowEnabled)
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun mergePerformanceTelemetryMergesAllNineGaugesAndFormatsRpmAndBorderColor() {
        val vehicle = TelemetryUiState(
            rpm = 900,
            rpmText = "900",
            rpmBorderColor = 0x24FFFFFF,
            turboBoost = 0.2f,
            boostText = "0.2 bar",
            coolantTemp = 75,
            engineLoad = 20f,
            intakeTemp = 18,
            batteryVoltage = 12.6f,
            oilTemp = 82,
            throttlePosition = 12f,
            mapPressure = 110f
        )
        val fullObd = ObdDashboardReading(
            rpm = 4150,
            mapKpa = 220,
            barometricKpa = 100,
            coolantC = 91,
            loadPercent = 84.5f,
            intakeC = 34,
            moduleVoltage = 14.2f,
            oilC = 104,
            throttlePercent = 78.0f
        )

        val merged = HomePerformanceDashboardController.mergePerformanceTelemetry(vehicle, fullObd)
        assertEquals(4150, merged.rpm)
        assertEquals("4150", merged.rpmText)
        assertEquals(0xFFFF1744.toInt(), merged.rpmBorderColor)
        assertEquals(1.2f, merged.turboBoost, 0.001f)
        assertEquals("1.2 bar", merged.boostText)
        assertEquals(91, merged.coolantTemp)
        assertEquals(84.5f, merged.engineLoad, 0.001f)
        assertEquals(34, merged.intakeTemp)
        assertEquals(14.2f, merged.batteryVoltage, 0.001f)
        assertEquals(104, merged.oilTemp)
        assertEquals(78.0f, merged.throttlePosition, 0.001f)
        assertEquals(220f, merged.mapPressure, 0.001f)

        val yellowMerged = HomePerformanceDashboardController.mergePerformanceTelemetry(
            vehicle,
            ObdDashboardReading(rpm = GaugeThresholds.RPM_YELLOW)
        )
        assertEquals(GaugeThresholds.RPM_YELLOW.toString(), yellowMerged.rpmText)
        assertEquals(0xFFFF9100.toInt(), yellowMerged.rpmBorderColor)

        val zeroRpmMerged = HomePerformanceDashboardController.mergePerformanceTelemetry(
            vehicle,
            ObdDashboardReading(rpm = 0)
        )
        assertEquals(0, zeroRpmMerged.rpm)
        assertEquals("--", zeroRpmMerged.rpmText)
        assertEquals(0x24FFFFFF, zeroRpmMerged.rpmBorderColor)

        assertSame(vehicle, HomePerformanceDashboardController.mergePerformanceTelemetry(vehicle, null))
    }

    @Test fun mergePerformanceTelemetryFallsBackToCanOrIcarForNullObdFields() {
        val vehicle = TelemetryUiState(
            rpm = 1850,
            rpmText = "1850",
            rpmBorderColor = 0x24FFFFFF,
            turboBoost = 0.4f,
            boostText = "0.4 bar",
            coolantTemp = 88,
            engineLoad = 41f,
            intakeTemp = 26,
            batteryVoltage = 13.9f,
            oilTemp = 96,
            throttlePosition = 33f,
            mapPressure = 140f
        )
        val partialObd = ObdDashboardReading(
            coolantC = 92,
            mapKpa = 165,
            barometricKpa = null
        )

        val merged = HomePerformanceDashboardController.mergePerformanceTelemetry(vehicle, partialObd)
        assertEquals(1850, merged.rpm)
        assertEquals("1850", merged.rpmText)
        assertEquals(0x24FFFFFF, merged.rpmBorderColor)
        assertEquals(0.4f, merged.turboBoost, 0.001f)
        assertEquals("0.4 bar", merged.boostText)
        assertEquals(92, merged.coolantTemp)
        assertEquals(41f, merged.engineLoad, 0.001f)
        assertEquals(26, merged.intakeTemp)
        assertEquals(13.9f, merged.batteryVoltage, 0.001f)
        assertEquals(96, merged.oilTemp)
        assertEquals(33f, merged.throttlePosition, 0.001f)
        assertEquals(165f, merged.mapPressure, 0.001f)
    }

    @Test fun obdReadingBeforeVehicleTelemetryMergesWhenTelemetryArrives() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        try {
            presentation.bindShell()
            presentation.onObdReading(
                ObdDashboardReading(rpm = 2400, mapKpa = 180, barometricKpa = 100)
            )
            assertEquals("OBD OK", binding.txtTelemetryStatusPerf.text.toString())
            assertEquals("2400", binding.txtRpmPerf.text.toString())
            assertEquals("0.8 bar", binding.txtBoostPerf.text.toString())

            presentation.onStatus(LauncherEventBus.TelemetryStatus.CANBUS)
            presentation.renderTelemetry(
                TelemetryUiState(
                    status = LauncherEventBus.TelemetryStatus.CANBUS,
                    rpm = 900,
                    rpmText = "900",
                    speed = 64
                ),
                100L
            )
            assertEquals("CAN + OBD", binding.txtTelemetryStatusPerf.text.toString())
            assertEquals("2400", binding.txtRpmPerf.text.toString())
            assertEquals("0.8 bar", binding.txtBoostPerf.text.toString())
            assertEquals("--", binding.txtVelocidadPerf.text.toString())
            presentation.onGpsSpeed(64)
            assertEquals("64", binding.txtVelocidadPerf.text.toString())
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun obdActiveStateAndStatusTextFollowLifecycleAndConnectionState() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        try {
            presentation.bindShell()
            assertFalse(presentation.obdActiveState.value)

            presentation.resume()
            assertTrue(presentation.obdActiveState.value)

            presentation.onStatus(LauncherEventBus.TelemetryStatus.TIMEOUT)
            assertEquals("SIN DATOS", binding.txtTelemetryStatusPerf.text.toString())
            assertEquals("OBD SIN DATOS", binding.txtObdStatusCruise.text.toString())

            presentation.onObdReading(ObdDashboardReading(rpm = 1200))
            assertEquals("OBD OK", binding.txtTelemetryStatusPerf.text.toString())
            assertEquals("OBD OK", binding.txtObdStatusCruise.text.toString())

            presentation.onStatus(LauncherEventBus.TelemetryStatus.CANBUS)
            assertEquals("CAN + OBD", binding.txtTelemetryStatusPerf.text.toString())

            presentation.pause()
            assertFalse(presentation.obdActiveState.value)
            assertEquals("CANBUS OK", binding.txtTelemetryStatusPerf.text.toString())
            assertEquals("OBD SIN DATOS", binding.txtObdStatusCruise.text.toString())

            presentation.resume()
            assertTrue(presentation.obdActiveState.value)
            presentation.destroy()
            assertFalse(presentation.obdActiveState.value)
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun adapterVoltageFallbackFlipsVoltageGaugeLabelAndOilMinus40MapsToUnknown() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        val labelField = binding.gaugeVoltage.javaClass.getDeclaredField("label").apply { isAccessible = true }
        val targetField = binding.gaugeVoltage.javaClass.getDeclaredField("targetValue").apply { isAccessible = true }
        val oilUnknownField = binding.gaugeOil.javaClass.getDeclaredField("isUnknown").apply { isAccessible = true }
        try {
            presentation.bindShell()
            assertEquals("VOLTAGE", labelField.get(binding.gaugeVoltage))

            presentation.onObdReading(ObdDashboardReading(adapterVoltage = 12.7f))
            assertEquals("ADAPTADOR", labelField.get(binding.gaugeVoltage))
            assertEquals(12.7f, targetField.getFloat(binding.gaugeVoltage), 0.001f)

            presentation.renderTelemetry(TelemetryUiState(batteryVoltage = 14.1f, oilTemp = -40), 100L)
            assertEquals("VOLTAGE", labelField.get(binding.gaugeVoltage))
            assertEquals(14.1f, targetField.getFloat(binding.gaugeVoltage), 0.001f)
            assertTrue(oilUnknownField.getBoolean(binding.gaugeOil))

            presentation.renderTelemetry(TelemetryUiState(oilTemp = 92), 200L)
            assertFalse(oilUnknownField.getBoolean(binding.gaugeOil))
            assertEquals("ADAPTADOR", labelField.get(binding.gaugeVoltage))
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun pauseCutsTripIntervalAndSweepActiveGatesTachoRpm() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val trip = TripComputer()
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), trip)
        val rpmTarget = binding.tachoViewPerformance.javaClass.getDeclaredField("rpmTarget").apply { isAccessible = true }
        try {
            presentation.bindShell()
            trip.tick(60, 1000L, 1000L)
            trip.tick(60, 2000L, 2000L)
            assertEquals(1000L, trip.elapsedMillis)

            presentation.pause()
            trip.tick(60, 4000L, 4000L)
            assertEquals(1000L, trip.elapsedMillis)

            presentation.resume()
            presentation.setSweepActive(true)
            presentation.renderSweep(4500, null)
            presentation.onObdReading(ObdDashboardReading(rpm = 2100))
            presentation.renderTelemetry(TelemetryUiState(rpm = 900, rpmText = "900"), 100L)
            assertEquals(4500f, rpmTarget.getFloat(binding.tachoViewPerformance), 0f)
            assertEquals(2100, presentation.currentMergedRpm())

            presentation.setSweepActive(false)
            presentation.renderTelemetry(TelemetryUiState(rpm = 900, rpmText = "900"), 200L)
            assertEquals(2100f, rpmTarget.getFloat(binding.tachoViewPerformance), 0f)
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun invalidateTelemetryCacheRerendersBothStatusLabels() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        try {
            presentation.bindShell()
            presentation.resume()
            presentation.onStatus(LauncherEventBus.TelemetryStatus.CANBUS)
            binding.txtTelemetryStatusPerf.text = "STALE"
            binding.txtObdStatusCruise.text = "STALE"

            presentation.invalidateTelemetryCache()
            assertEquals("CANBUS OK", binding.txtTelemetryStatusPerf.text.toString())
            assertEquals("OBD SIN DATOS", binding.txtObdStatusCruise.text.toString())

        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun safetyRendererControlsSpeedVisibilityAndThermalReapplyUpdatesStatus() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val views = HomeViews()
        val presentation = HomePerformanceDashboardController(binding, views, TripComputer())
        try {
            presentation.bindShell()
            val renderer = AndroidHomePerformanceSafetyRenderer(
                performanceDashboard = { presentation },
                views = views,
                cardDashboard = { null },
                cruisePanel = { null }
            )
            renderer.setMode(active = false, showSpeed = false)
            assertEquals(View.GONE, binding.txtVelocidadPerf.visibility)
            assertEquals(View.GONE, views.txtKmh?.visibility)

            renderer.setMode(active = false, showSpeed = true)
            assertEquals(View.VISIBLE, binding.txtVelocidadPerf.visibility)
            assertEquals(View.VISIBLE, views.txtKmh?.visibility)

            val budget = HomeThermalBudgetController(
                renderStatus = { text, hot, _, hasCpuTemperature ->
                    presentation.renderThermalStatus(text, hot, hasCpuTemperature)
                },
                aplicarNivelesTermicos = {},
                calmarDecoraciones = {},
                restaurarPreferenciaMovimiento = {},
                refrescarDecoracionesMusica = {},
                isReverseActive = { false },
                reduceMotionWhileDriving = { false }
            )
            budget.onThermalUpdate(ThermalLevel.WARM, 78)
            binding.txtThermalStatusPerf.text = "TEMP N/A"
            budget.reapplyStatus()
            assertEquals("CPU 78°C · 20 FPS", binding.txtThermalStatusPerf.text.toString())

            assertEquals("31", HomeTelemetryFormatter.formatTripAvgSpeed(50.0, inKm = false))
            assertEquals(50.0 / 1.609344, HomeTelemetryFormatter.kmToMiles(50.0), 0.0001)
            assertEquals((50f / 1.609344).toFloat(), HomeTelemetryFormatter.kmToMiles(50f), 0.0001f)
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }

    @Test fun resumeWhileMcuSleepsPausesInsteadOfActivatingObdOrMotion() {
        val powerField = com.ruben.launcherruby.utils.JancarMcuEventMonitor::class.java
            .getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val power = powerField.get(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
            as kotlinx.coroutines.flow.MutableStateFlow<com.ruben.launcherruby.utils.McuState>
        val previous = power.value
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().visible()
        val binding = ActivityHomePerformanceBinding.inflate(owner.get().layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        val motion = binding.tachoViewPerformance.javaClass.getDeclaredField("motionActive").apply { isAccessible = true }
        try {
            presentation.bindShell()
            presentation.resume()
            assertTrue(presentation.obdActiveState.value)
            assertTrue(motion.getBoolean(binding.tachoViewPerformance))

            power.value = previous.copy(powerAwake = false, accActive = false)
            presentation.resume()
            assertFalse(presentation.obdActiveState.value)
            assertFalse(motion.getBoolean(binding.tachoViewPerformance))
        } finally {
            power.value = previous
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }
}
