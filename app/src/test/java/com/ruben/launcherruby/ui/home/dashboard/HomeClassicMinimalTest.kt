package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.graphics.Rect
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.hardware.obd.C4FapFormat
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.ObdDashboardReading
import com.ruben.launcherruby.hardware.obd.ObdLiveStage
import com.ruben.launcherruby.hardware.obd.ObdLiveState
import com.ruben.launcherruby.hardware.obd.ObdPidReading
import com.ruben.launcherruby.hardware.obd.ObdPidStatus
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.views.VerticalVolumeSliderView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeClassicMinimalTest {
    private inline fun withController(
        block: (ContextThemeWrapper, ActivityHomeBinding, HomeClassicDashboardController) -> Unit
    ) {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val scope = CoroutineScope(SupervisorJob())
        val controller = HomeClassicDashboardController(context, scope, binding, HomeViews()) {}
        try {
            block(context, binding, controller)
        } finally {
            controller.destroy()
            scope.cancel()
        }
    }

    @Test fun obdActiveOnlyWhileResumedAndVisibleInMinimalClassic() = withController { _, _, controller ->
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            "com.ruben.launcherruby.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        )
        controller.setMinimal(enabled = true, showObd = true)
        assertFalse(controller.obdActiveState.value)
        controller.resume()
        assertTrue(controller.obdActiveState.value)
        controller.setMinimal(enabled = true, showObd = false)
        assertFalse(controller.obdActiveState.value)
        controller.setMinimal(enabled = true, showObd = true)
        assertTrue(controller.obdActiveState.value)
        controller.pause()
        assertFalse(controller.obdActiveState.value)
    }

    @Test fun minimalSpeedAndTachoHaveIndependentVisibility() = withController { context, binding, controller ->
            controller.setMinimal(enabled = true, showObd = false)
            assertEquals(View.GONE, binding.classicSpeedometer.visibility)
            assertEquals(View.GONE, binding.classicObdTachoGroup.visibility)
            assertEquals(View.VISIBLE, binding.minimalSpeedGroup.visibility)
            assertEquals("--", binding.txtMinimalSpeed.text.toString())
            controller.onGpsSpeed(0)
            assertEquals("0", binding.txtMinimalSpeed.text.toString())
            controller.setSpeedUnit(false)
            controller.onGpsSpeed(50)
            assertEquals("31", binding.txtMinimalSpeed.text.toString())
            assertEquals("mph", binding.txtMinimalUnit.text.toString())
            controller.onGpsSpeed(null)
            assertEquals("--", binding.txtMinimalSpeed.text.toString())

            controller.setMinimal(enabled = true, showObd = true)
            assertEquals(View.GONE, binding.classicSpeedometer.visibility)
            assertEquals(View.GONE, binding.minimalSpeedGroup.visibility)
            assertEquals(View.VISIBLE, binding.classicObdTachoGroup.visibility)
            controller.onGpsSpeed(50)
            assertEquals("31 mph", binding.txtClassicObdSpeed.text.toString())
            controller.onObdState(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 2_150)))
            assertEquals("2150 rpm", binding.txtClassicObdRpm.text.toString())
            controller.onObdState(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 0)))
            assertEquals("0 rpm", binding.txtClassicObdRpm.text.toString())
            controller.onObdState(ObdLiveState.unavailable)
            assertEquals(context.getString(R.string.classic_reading_unavailable), binding.txtClassicObdRpm.text.toString())
            controller.setSpeedVisible(false)
            assertEquals(View.VISIBLE, binding.classicSpeedCard.visibility)
            assertEquals(View.GONE, binding.txtClassicObdSpeed.visibility)
            assertEquals(View.VISIBLE, binding.classicObdTachoGroup.visibility)

            controller.setMinimal(false)
            assertEquals(View.VISIBLE, binding.classicSpeedometer.visibility)
            assertEquals(View.GONE, binding.minimalSpeedGroup.visibility)
            assertEquals(View.GONE, binding.classicObdTachoGroup.visibility)
    }
    @Test fun minimalPlacesDrivingInformationAboveMusicAndRestoresNormal() = withController { context, binding, controller ->
            for ((width, height) in listOf(800 to 480, 1024 to 600, 1280 to 720)) {
                controller.setMinimal(false)
                HomeGraphicsQualityStyler.apply(binding.root, "classic", "standard", Color.RED,
                    allowEntryFeedback = false, primaryColor = Color.BLACK)
                layoutAt(binding.root, context.resources.displayMetrics.density, width, height)
                val normalMusic = listOf(binding.classicMusicCard.left, binding.classicMusicCard.top,
                    binding.classicMusicCard.right, binding.classicMusicCard.bottom)
                controller.setMinimal(true)
                HomeGraphicsQualityStyler.apply(binding.root, "classic", "minimal", Color.RED,
                    allowEntryFeedback = false, primaryColor = Color.BLACK)
                binding.classicWeatherCard.txtWeatherCity.text = "Madrid"
                binding.classicWeatherCard.txtWeatherSource.text = "Vehículo"
                binding.classicWeatherCard.txtWeatherDescription.text = "Despejado"
                binding.txtMinimalSpeed.text = "120"
                layoutAt(binding.root, context.resources.displayMetrics.density, width, height)
                val speed = binding.classicSpeedCard
                val music = binding.classicMusicCard
                val weather = binding.classicWeatherCard.root
                val route = binding.classicSafeRouteCard
                val connectivity = binding.classicConnectivityCard
                val volume = binding.classicVolumeCard.root
                assertTrue(speed.bottom <= weather.top)
                assertTrue(weather.right <= route.left)
                assertTrue(route.bottom <= connectivity.top)
                assertTrue(connectivity.bottom <= music.top)
                assertTrue(music.right <= volume.left)
                assertTrue(music.height > 0 && route.height > 0 && volume.width > 0)
                assertTrue(binding.classicVolumeCard.classicVolumeSeek.width > 0)
                val minTouch = (48 * context.resources.displayMetrics.density).toInt()
                listOf(binding.rowBluetooth, binding.rowWifi, binding.rowGps).forEach { row ->
                    assertTrue("connectivity row height ${row.height} < $minTouch", row.height >= minTouch)
                }
                assertContained(music, binding.btnPlayPause)
                assertContained(weather, binding.classicWeatherCard.txtWeatherDescription)
                assertContained(weather, binding.classicWeatherCard.txtClassicHvac)
                assertTrue(binding.classicWeatherCard.classicWeatherOutside.right <= binding.classicWeatherCard.classicWeatherHvac.left)
                assertContained(speed, binding.classicObdTachoGroup)
                assertContained(speed, binding.txtClassicObdRpm)
                assertContained(volume, binding.classicVolumeCard.classicVolumeSeek)
                assertContained(connectivity, binding.root.findViewById<TextView>(R.id.txtClassicBattery))
                assertContained(connectivity, binding.root.findViewById<TextView>(R.id.txtClassicFapPressure))
                assertContained(route, binding.safeRouteViewClassic)
                assertContained(route, binding.root.findViewById<TextView>(R.id.txtClassicCoolant))
                assertContained(route, binding.root.findViewById<TextView>(R.id.txtClassicLoad))
                assertEquals(View.VISIBLE, binding.root.findViewById<View>(R.id.classicQuickStatus).visibility)
                assertTrue(binding.root.findViewById<View>(R.id.classicFapReading).width > binding.classicVehicleReadings.width)
                controller.setMinimal(false)
                HomeGraphicsQualityStyler.apply(binding.root, "classic", "standard", Color.RED,
                    allowEntryFeedback = false, primaryColor = Color.BLACK)
                layoutAt(binding.root, context.resources.displayMetrics.density, width, height)
                assertEquals(View.GONE, binding.classicWeatherCard.classicWeatherHvac.visibility)
                assertEquals(View.GONE, binding.root.findViewById<View>(R.id.classicQuickStatus).visibility)
                assertEquals(normalMusic, listOf(binding.classicMusicCard.left, binding.classicMusicCard.top,
                    binding.classicMusicCard.right, binding.classicMusicCard.bottom))
            }
    }

    @Test
    @Config(qualifiers = "land-hdpi")
    fun compactPhysicalViewportKeepsFapValuesAndTachometerLabelsSeparate() = withController { context, binding, controller ->
        controller.setMinimal(true)
        controller.onGpsSpeed(120)
        controller.onObdState(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 2_500)))
        controller.renderFap(C4FapReading(false, 123, 0, 1.5, 24, 0, 0, 1_700_000_000_000))
        layoutAt(binding.root, 1f, 800, 480)

        val numbers = binding.txtClassicObdSpeed.parent as View
        assertTrue(binding.classicObdTacho.height > 0)
        assertTrue(binding.classicObdTacho.bottom <= numbers.top)
        val minValueHeightPx = (12f * context.resources.displayMetrics.scaledDensity).toInt()
        for (reading in listOf(binding.txtClassicObdSpeed, binding.txtClassicObdRpm,
            binding.root.findViewById<TextView>(R.id.txtClassicFapDistance),
            binding.root.findViewById<TextView>(R.id.txtClassicFapPressure))) {
            // Robolectric uses a fixed ~35px stub line metric and skips autoSize, so guard against collapsed height (< 12sp).
            assertTrue("Reading is collapsed: ${reading.text} ${reading.width}x${reading.height} < $minValueHeightPx",
                reading.layout != null && reading.height >= minValueHeightPx)
        }
        val dots = binding.root.findViewById<View>(R.id.classicObdPageDots)
        assertTrue(dots.height >= (48 * context.resources.displayMetrics.density).toInt())
    }

    @Test fun fapSnapshotAndThemeForegroundAreReadable() = withController { context, binding, controller ->
            controller.renderTelemetry(TelemetryUiState(batteryVoltage = 12.5f), 0)
            controller.setMinimal(true)
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicBattery).text.contains("12"))
            controller.invalidateTelemetryCache()
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicBattery).text.contains("—"))
            controller.renderFap(C4FapReading(false, 123, 0, 1.5, 24, 0, 0, 1_700_000_000_000,
                C4FapFormat.BR2_C0_PROVISIONAL))
            assertEquals("123 km", binding.root.findViewById<TextView>(R.id.txtClassicFapDistance).text.toString())
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicFapTitle).text.startsWith("FAP prov."))
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicFapSoot).text.contains("g/L"))
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicFapPressure).text.contains("24 mbar"))
            controller.renderFap(null)
            assertEquals(context.getString(R.string.classic_fap_no_reading), binding.root.findViewById<TextView>(R.id.txtClassicFapDistance).text.toString())
            assertEquals(context.getString(R.string.classic_fap_title), binding.root.findViewById<TextView>(R.id.txtClassicFapTitle).text.toString())
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicFapSoot).text.contains("—"))
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicFapPressure).text.contains("—"))
            controller.onObdState(ObdLiveState(ObdLiveStage.CONNECTING))
            assertEquals(context.getString(R.string.classic_obd_connecting), binding.root.findViewById<TextView>(R.id.txtClassicObdStatus).text.toString())
            controller.onObdState(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(
                coolantC = 88, mapKpa = 140, barometricKpa = 100, loadPercent = 42f
            )))
            assertEquals(context.getString(R.string.classic_obd_live), binding.root.findViewById<TextView>(R.id.txtClassicObdStatus).text.toString())
            assertEquals("88 °C", binding.root.findViewById<TextView>(R.id.txtClassicCoolant).text.toString())
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicTurbo).text.contains("bar"))
            assertEquals("42%", binding.root.findViewById<TextView>(R.id.txtClassicLoad).text.toString())
            for (background in listOf(Color.BLACK, Color.WHITE)) {
                HomeGraphicsQualityStyler.apply(binding.root, "classic", "minimal", Color.RED,
                    allowEntryFeedback = false, primaryColor = background)
                val speedCardBg = binding.classicSpeedCard.cardBackgroundColor.defaultColor
                assertTrue(speedCardBg != Color.TRANSPARENT)
                val visibleBg = ColorUtils.compositeColors(speedCardBg, background)
                assertTrue(ColorUtils.calculateContrast(binding.txtMinimalSpeed.currentTextColor, visibleBg) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(binding.txtClassicObdSpeed.currentTextColor, visibleBg) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(binding.txtClassicObdRpm.currentTextColor, visibleBg) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(binding.root.findViewById<TextView>(R.id.txtClassicCoolant).currentTextColor, visibleBg) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(binding.root.findViewById<TextView>(R.id.txtClassicIntake).currentTextColor, visibleBg) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(binding.root.findViewById<TextView>(R.id.txtClassicMaf).currentTextColor, visibleBg) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(binding.txtClockMap.currentTextColor, background) >= 4.5)
            }
    }

    @Test fun climateShowsTheDriverSetpointOnlyInMinimalAndClearsItOnPause() = withController { context, binding, controller ->
            controller.renderTelemetry(TelemetryUiState(driverHvacSetpoint = HvacSetpoint(celsius = 21f)), 0)
            assertEquals(View.GONE, binding.classicWeatherCard.classicWeatherHvac.visibility)
            controller.setMinimal(true)
            assertEquals("21 °C", binding.classicWeatherCard.txtClassicHvac.text.toString())
            controller.renderTelemetry(
                TelemetryUiState(coolantTemp = 89, driverHvacSetpoint = HvacSetpoint(limit = HvacSetpoint.Limit.LO)),
                0
            )
            assertEquals("LO", binding.classicWeatherCard.txtClassicHvac.text.toString())
            assertEquals("89 °C", binding.root.findViewById<TextView>(R.id.txtClassicCoolant).text.toString())
            controller.pause()
            assertEquals(context.getString(R.string.classic_reading_unavailable), binding.classicWeatherCard.txtClassicHvac.text.toString())
            assertEquals(context.getString(R.string.classic_obd_unavailable), binding.root.findViewById<TextView>(R.id.txtClassicObdStatus).text.toString())
            assertEquals(context.getString(R.string.classic_reading_unavailable), binding.root.findViewById<TextView>(R.id.txtClassicCoolant).text.toString())
            controller.renderTelemetry(
                TelemetryUiState(batteryVoltage = 12.6f, coolantTemp = 89, driverHvacSetpoint = HvacSetpoint(celsius = 21f)),
                0
            )
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicBattery).text.contains("12"))
            assertEquals("21 °C", binding.classicWeatherCard.txtClassicHvac.text.toString())
            assertEquals("89 °C", binding.root.findViewById<TextView>(R.id.txtClassicCoolant).text.toString())
    }

    @Test fun minimalWithoutObdMovesVolumeVerticalAndExpandsMusicAndSafeRoute() = withController { context, binding, controller ->
            for ((width, height) in listOf(800 to 480, 1024 to 600, 1280 to 720)) {
                controller.setMinimal(enabled = true, showObd = false)
                layoutAt(binding.root, context.resources.displayMetrics.density, width, height)
                assertNull(binding.root.findViewById<View>(R.id.classicFapReading))
                assertNull(binding.root.findViewById<View>(R.id.classicQuickStatus))
                assertEquals(View.GONE, binding.classicVolumeCard.classicVolumeSeek.visibility)
                assertEquals(View.VISIBLE, binding.classicVolumeCard.classicVolumeVerticalSeek.visibility)
                val route = binding.classicSafeRouteCard
                val connectivity = binding.classicConnectivityCard
                val music = binding.classicMusicCard
                val volume = binding.classicVolumeCard.root
                assertTrue(route.right <= volume.left)
                assertTrue(connectivity.right <= volume.left)
                assertTrue(volume.bottom <= music.top)
                assertEquals(volume.right, music.right)
                assertTrue(binding.classicVolumeCard.classicVolumeVerticalSeek.height > 0)
                val minTouch = (48 * context.resources.displayMetrics.density).toInt()
                listOf(binding.rowBluetooth, binding.rowWifi, binding.rowGps).forEach { row ->
                    assertTrue("connectivity row height ${row.height} < $minTouch", row.height >= minTouch)
                }
                assertContained(route, binding.safeRouteViewClassic)
                assertContained(connectivity, binding.txtClassicRange)
                assertContained(volume, binding.classicVolumeCard.classicVolumeVerticalSeek)
                assertContained(volume, binding.classicVolumeCard.btnVolumeUp)
                assertContained(volume, binding.classicVolumeCard.btnVolumeDown)
                assertContained(music, binding.btnPlayPause)
                controller.setSpeedVisible(false)
                controller.setMinimal(false)
                layoutAt(binding.root, context.resources.displayMetrics.density, width, height)
                assertEquals(View.VISIBLE, binding.classicVolumeCard.classicVolumeSeek.visibility)
                assertEquals(View.GONE, binding.classicVolumeCard.classicVolumeVerticalSeek.visibility)
                assertEquals(View.GONE, binding.txtKmh.visibility)
                controller.setSpeedVisible(true)
            }
    }

    @Test fun weatherKeepsTheSameDrawableUntilConditionsChange() = withController { _, binding, controller ->
        val weather = WeatherUiState(tempStr = "21°")
        val icon = binding.classicWeatherCard.imgWeatherIcon
        controller.renderWeather(weather)
        val cloudy = requireNotNull(icon.drawable)
        controller.renderWeather(weather.copy(tempStr = "22°", staleAlpha = 0.6f))
        org.junit.Assert.assertSame(cloudy, icon.drawable)
        assertEquals(0.6f, icon.alpha, 0.001f)
        controller.renderWeather(weather.copy(iconRes = R.drawable.ic_weather_rain))
        org.junit.Assert.assertNotSame(cloudy, icon.drawable)
    }

    @Test fun lightMinimalWeatherBadgeIsReadableAndVerticalVolumeIgnoresCancel() = withController { context, binding, controller ->
            controller.setMinimal(enabled = true, showObd = false)
            controller.setMinimalSurfaceTone(true)
            HomeGraphicsQualityStyler.apply(binding.root, "classic", "minimal", Color.BLUE,
                allowEntryFeedback = false, primaryColor = Color.WHITE)
            controller.renderWeather(WeatherUiState(sourceLabel = "Tiempo", sourceColor = 0x66FFFFFF))
            val weatherBg = ColorUtils.compositeColors(
                binding.classicWeatherCard.root.cardBackgroundColor.defaultColor, Color.WHITE)
            val pillBg = ColorUtils.compositeColors(0x14000000, weatherBg)
            assertTrue(ColorUtils.calculateContrast(binding.classicWeatherCard.txtWeatherSource.currentTextColor, pillBg) >= 4.5)

            controller.setMinimal(enabled = true, showObd = true)
            HomeGraphicsQualityStyler.apply(binding.root, "classic", "minimal", Color.BLUE,
                allowEntryFeedback = false, primaryColor = Color.WHITE)
            val coolant = binding.root.findViewById<TextView>(R.id.txtClassicCoolant)
            val routeBg = ColorUtils.compositeColors(binding.classicSafeRouteCard.cardBackgroundColor.defaultColor, Color.WHITE)
            assertTrue(ColorUtils.calculateContrast(coolant.currentTextColor, routeBg) >= 4.5)

            val slider = VerticalVolumeSliderView(context)
            slider.layout(0, 0, 60, 200)
            slider.max = 15
            slider.progress = 5
            val events = mutableListOf<Pair<Int?, Boolean>>()
            slider.onVolumeInteraction = { p, f -> events.add(p to f) }
            slider.onTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 30f, 130f, 0))
            val countAfterFirstMove = events.size
            slider.onTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 30f, 130f, 0))
            assertEquals(countAfterFirstMove, events.size)
            val beforeCancel = slider.progress
            var clicked = false
            slider.setOnClickListener { clicked = true }
            slider.onTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 30f, 0f, 0))
            assertEquals(beforeCancel, slider.progress)
            assertFalse(clicked)
            assertEquals(null to true, events.last())
    }

    @Test fun batteryFallsBackToObdModuleAndAdapterVoltageAndResetsOnPause() = withController { context, binding, controller ->
            controller.setMinimal(true)
            val battery = binding.root.findViewById<TextView>(R.id.txtClassicBattery)
            controller.onObdState(
                ObdLiveState(
                    stage = ObdLiveStage.LIVE,
                    reading = ObdDashboardReading(moduleVoltage = 13.8f, adapterVoltage = 14.4f)
                )
            )
            assertTrue(battery.text.contains("13"))
            controller.onObdState(
                ObdLiveState(
                    stage = ObdLiveStage.LIVE,
                    reading = ObdDashboardReading(adapterVoltage = 14.4f)
                )
            )
            assertTrue(battery.text.contains("14"))
            controller.onObdState(ObdLiveState.unavailable)
            assertEquals(context.getString(R.string.classic_reading_unavailable), battery.text.toString())
            controller.onObdState(
                ObdLiveState(
                    stage = ObdLiveStage.LIVE,
                    reading = ObdDashboardReading(adapterVoltage = 14.4f)
                )
            )
            assertTrue(battery.text.contains("14"))
            controller.pause()
            assertEquals(context.getString(R.string.classic_reading_unavailable), battery.text.toString())
    }

    @Test fun freshGearSamplesAndHiddenMotorPageUpdateIndependently() = withController { context, binding, controller ->
        controller.setMinimal(enabled = true, showObd = true)
        val intake = binding.root.findViewById<TextView>(R.id.txtClassicIntake)
        val unavailable = context.getString(R.string.classic_reading_unavailable)
        val reading = ObdDashboardReading(rpm = 1_850, speedKmh = 50, intakeC = 32)
        val rpm = ObdPidReading(1_850, "rpm", 100L, 0L, null, ObdPidStatus.OK)
        val state = ObdLiveState(ObdLiveStage.LIVE, reading, pids = mapOf("010C" to rpm))

        controller.onObdState(state)
        controller.onObdState(state.copy(reading = reading.copy(intakeC = 33)))
        assertEquals(unavailable, binding.txtClassicObdGear.text.toString())
        assertEquals(unavailable, intake.text.toString())

        val updated = state.copy(reading = reading.copy(intakeC = 33))
        val confirmed = updated.copy(
            pids = mapOf("010C" to rpm.copy(receivedAtMs = 200L))
        )
        controller.onObdState(confirmed)
        assertEquals("3ª", binding.txtClassicObdGear.text.toString())
        assertEquals(unavailable, intake.text.toString())
        controller.setObdPage(1)
        assertEquals("33 °C", intake.text.toString())
        controller.onObdState(confirmed.copy(reading = reading.copy(intakeC = 34)))
        assertEquals("34 °C", intake.text.toString())
    }

    @Test fun classicObdMotorPageSwitchesByDotTapAndSwipeAndResetsOnPause() = withController { context, binding, controller ->
            controller.setMinimal(enabled = true, showObd = true)
            val pages = binding.root.findViewById<android.widget.ViewFlipper>(R.id.classicObdPages)
            val dots = binding.root.findViewById<View>(R.id.classicObdPageDots)
            val panel = binding.root.findViewById<View>(R.id.classicFapReading)
            val unavailable = context.getString(R.string.classic_reading_unavailable)

            controller.onObdState(
                ObdLiveState(
                    stage = ObdLiveStage.LIVE,
                    reading = ObdDashboardReading(
                        rpm = 1_850,
                        speedKmh = 50,
                        intakeC = 32,
                        fuelRailKpa = 28_000,
                        barometricKpa = 101,
                        mafGps = 14.3
                    )
                )
            )
            // Distinct (rpm, speed) pairs confirm 3rd gear after 2 samples without slow-PID double counting.
            controller.onObdState(
                ObdLiveState(
                    stage = ObdLiveStage.LIVE,
                    reading = ObdDashboardReading(
                        rpm = 1_860,
                        speedKmh = 50,
                        intakeC = 32,
                        fuelRailKpa = 28_000,
                        barometricKpa = 101,
                        mafGps = 14.4
                    )
                )
            )
            assertEquals(0, pages.displayedChild)
            assertEquals("1860 rpm", binding.txtClassicObdRpm.text.toString())
            assertEquals("3ª", binding.txtClassicObdGear.text.toString())
            assertEquals("50 km/h", binding.txtClassicObdSpeed.text.toString())
            val density = context.resources.displayMetrics.density
            layoutAt(binding.root, density, 800, 480)
            assertTrue(dots.height >= (48 * density).toInt())

            dots.performClick()
            assertEquals(1, pages.displayedChild)
            assertEquals("32 °C", binding.root.findViewById<TextView>(R.id.txtClassicIntake).text.toString())
            assertEquals("280 bar", binding.root.findViewById<TextView>(R.id.txtClassicThrottle).text.toString())
            assertEquals("101 kPa", binding.root.findViewById<TextView>(R.id.txtClassicBarometric).text.toString())
            assertTrue(binding.root.findViewById<TextView>(R.id.txtClassicMaf).text.toString().contains("g/s"))

            controller.onObdState(
                ObdLiveState(
                    stage = ObdLiveStage.LIVE,
                    reading = ObdDashboardReading(rpm = 750, speedKmh = 0)
                )
            )
            assertEquals(unavailable, binding.txtClassicObdGear.text.toString())

            val left = pages.left + pages.width * 0.15f
            val right = pages.left + pages.width * 0.85f
            val y = pages.top + pages.height / 2f
            panel.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, left, y, 0))
            panel.dispatchTouchEvent(MotionEvent.obtain(0, 10, MotionEvent.ACTION_MOVE, right, y, 0))
            panel.dispatchTouchEvent(MotionEvent.obtain(0, 20, MotionEvent.ACTION_UP, right, y, 0))
            assertEquals(0, pages.displayedChild)

            panel.dispatchTouchEvent(MotionEvent.obtain(100, 100, MotionEvent.ACTION_DOWN, right, y, 0))
            panel.dispatchTouchEvent(MotionEvent.obtain(100, 110, MotionEvent.ACTION_MOVE, left, y, 0))
            panel.dispatchTouchEvent(MotionEvent.obtain(100, 120, MotionEvent.ACTION_UP, left, y, 0))
            assertEquals(1, pages.displayedChild)

            controller.pause()
            assertEquals(0, pages.displayedChild)
            assertEquals(unavailable, binding.txtClassicObdRpm.text.toString())
            assertEquals(unavailable, binding.txtClassicObdGear.text.toString())
            assertEquals(unavailable, binding.root.findViewById<TextView>(R.id.txtClassicIntake).text.toString())
            assertEquals(unavailable, binding.root.findViewById<TextView>(R.id.txtClassicThrottle).text.toString())
            assertEquals(unavailable, binding.root.findViewById<TextView>(R.id.txtClassicBarometric).text.toString())
            assertEquals(unavailable, binding.root.findViewById<TextView>(R.id.txtClassicMaf).text.toString())
    }

    @Test
    @Config(qualifiers = "land-hdpi")
    fun compactPhysicalRadioKeepsAlbumAndTransportTargetsUsable() = withController { context, binding, controller ->
        binding.btnPlayPause.visibility = View.GONE
        binding.radioWaveView.visibility = View.VISIBLE
        controller.setMinimal(true)
        layoutAt(binding.root, 1f, 800, 480)

        val album = binding.cardAlbum
        val wave = binding.radioWaveView
        val minTarget = (48 * context.resources.displayMetrics.density).toInt()
        assertTrue("Album collapsed to ${album.height}px", album.height >= minTarget)
        // 800x480px land-hdpi leaves ~84dp usable height; 48dp buttons + 30dp icon may collapse the wave.
        if (wave.width > 0 && wave.height > 0) {
            assertTrue(wave.left >= album.right)
            assertTrue(wave.bottom <= binding.controlsLayout.top)
        }
        assertTrue(binding.btnPrev.height >= minTarget)
        assertTrue(binding.btnNext.height >= minTarget)

        binding.btnPlayPause.visibility = View.VISIBLE
        binding.radioWaveView.visibility = View.GONE
        layoutAt(binding.root, 1f, 800, 480)
        assertTrue("Music album collapsed to ${album.height}px", album.height >= minTarget)
        assertTrue(binding.btnPlayPause.height >= minTarget)
    }

    @Test fun compactNonPanoramicRadioInlineWaveKeepsControlsClearOfAlbum() = withController { context, binding, _ ->
        val density = context.resources.displayMetrics.density
        binding.btnPlayPause.visibility = View.GONE
        binding.btnShuffle.visibility = View.GONE
        binding.btnRepeat.visibility = View.GONE
        binding.radioWaveView.visibility = View.VISIBLE
        layoutAt(binding.musicWidget, density, 260, 110)
        assertTrue(
            "Expected controls right of album: controls=${binding.controlsLayout.left} album=${binding.cardAlbum.right}",
            binding.controlsLayout.left >= binding.cardAlbum.right
        )
    }

    @Test fun classicMinimalPlacesRadioWaveBesideAlbumAndRestoresNormalBelow() = withController { context, binding, controller ->
            val density = context.resources.displayMetrics.density
            val album = binding.cardAlbum
            val wave = binding.radioWaveView
            binding.btnPlayPause.visibility = View.GONE
            wave.visibility = View.VISIBLE

            controller.setMinimal(enabled = true, showObd = true)
            layoutAt(binding.root, density, 800, 480)
            assertTrue("Expected wave right of album at 800x480: wave=${wave.left} album=${album.right}", wave.left >= album.right)
            assertTrue("Expected wave height > 16dp at 800x480: ${wave.height}", wave.height > (16 * density).toInt())

            layoutAt(binding.root, density, 1280, 720)
            assertTrue("Expected wave right of album at 1280x720: wave=${wave.left} album=${album.right}", wave.left >= album.right)
            assertTrue("Expected wave height >= 32dp at 1280x720: ${wave.height}", wave.height >= (32 * density).toInt())

            controller.setMinimal(enabled = false)
            layoutAt(binding.root, density, 1280, 720)
            assertTrue("Expected wave below album in normal Classic: wave=${wave.top} album=${album.bottom}", wave.top >= album.bottom)
    }

    private fun layoutAt(root: View, density: Float, width: Int, height: Int) {
        val w = (width * density).toInt()
        val h = (height * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
    }

    private fun assertContained(parent: ViewGroup, child: View) {
        val bounds = Rect(0, 0, child.width, child.height)
        parent.offsetDescendantRectToMyCoords(child, bounds)
        assertTrue("child outside parent: $bounds in ${parent.width}x${parent.height}",
            bounds.left >= 0 && bounds.top >= 0 && bounds.right <= parent.width && bounds.bottom <= parent.height)
    }
}
