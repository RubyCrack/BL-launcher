package com.ruben.launcherruby.ui.home.dashboard

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.weather.WeatherManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.HomeWeatherUiMapper
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import com.ruben.launcherruby.ui.views.ClassicSpeedometerView
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeDashboardPresentationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun severeWeatherCodesFitOnAllDashboards() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val inflater = LayoutInflater.from(context)
        val classicBinding = ActivityHomeBinding.inflate(inflater)
        val cardBinding = ActivityHomeCardBinding.inflate(inflater)
        val cruiseBinding = ActivityHomePerformanceBinding.inflate(inflater)
        val owner = TestOwner()
        val classic = HomeClassicDashboardController(context, owner.lifecycleScope, classicBinding, HomeViews()) {}
        val card = HomeCardDashboardController(cardBinding, HomeViews(), {}, {}, {}, {}, {})
        val music = MusicManager(context, ProfilePrefsManager(context))
        val cruise = HomeCruisePanelController(cruiseBinding, music)
        try {
            classic.bindShell()
            card.bindShell()
            cruiseBinding.safeRouteViewPerformance.visibility = View.VISIBLE
            cruise.setSafetyMode(true)
            for ((code, label, iconRes) in listOf(
                Triple(82, "Chubascos fuertes", R.drawable.ic_weather_rain),
                Triple(97, "Tormenta fuerte", R.drawable.ic_weather_thunderstorm)
            )) {
                val weather = HomeWeatherUiMapper.map(WeatherManager.WeatherState(
                    temperatura = 18, tempCelsius = 18, textoCorto = "18°C", cityName = "Madrid", weathercode = code
                ))
                classic.renderWeather(weather)
                card.renderWeather(weather)
                cruise.onWeatherUi(weather)
                val actualIcon = classicBinding.classicWeatherCard.imgWeatherIcon.drawable.toBitmap(58, 58)
                val expectedIcon = requireNotNull(context.getDrawable(iconRes)).toBitmap(58, 58)
                assertTrue("Wrong icon for weather code $code", actualIcon.sameAs(expectedIcon))
                val widgets = listOf(
                    classicBinding.root to classicBinding.classicWeatherCard.txtWeatherDescription,
                    cardBinding.root to cardBinding.txtWeatherDesc,
                    cruiseBinding.root to cruiseBinding.txtWeatherDescCruise
                )
                for ((width, height) in listOf(1024 to 600, 1280 to 720)) {
                    for ((root, description) in widgets) {
                        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, width, height)
                        assertEquals(label, description.text.toString())
                        val layout = requireNotNull(description.layout)
                        val widget = context.resources.getResourceEntryName(description.id)
                        assertTrue("Clipped label for code $code at ${width}px in $widget (${layout.height}/${description.height}px)",
                            layout.height <= description.height)
                        assertTrue("Ellipsized label for code $code at ${width}px in $widget (${description.width}px)",
                            (0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 })
                    }
                }
            }
        } finally {
            classic.destroy()
            card.destroy()
            music.liberar()
            owner.lifecycleScope.cancel()
        }
    }

    @Test fun needleSweepNeverChangesRealNumericSpeedOrRpm() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val cardBinding = ActivityHomeCardBinding.inflate(LayoutInflater.from(context))
        val performanceBinding = ActivityHomePerformanceBinding.inflate(LayoutInflater.from(context))
        val cardViews = HomeViews()
        val performanceViews = HomeViews()
        val card = HomeCardDashboardController(cardBinding, cardViews, {}, {}, {}, {}, {})
        val performance = HomePerformanceDashboardController(performanceBinding, performanceViews, TripComputer())
        val reading = TelemetryUiState(rpm = 800, rpmText = "800", speed = 0)
        for ((controller, views) in listOf(card to cardViews, performance to performanceViews)) {
            controller.bindShell()
            controller.onGpsSpeed(0) // Performance displays GPS speed even when CAN is available.
            controller.renderTelemetry(reading, 100L)
            val speed = requireNotNull(views.txtVelocidad)
            val writes = mutableListOf<String>()
            speed.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes += s.toString() }
                override fun afterTextChanged(s: Editable?) {}
            })
            controller.renderSweep(8000, 240)
            controller.renderSweep(0, null)
            controller.invalidateTelemetryCache()
            controller.renderTelemetry(reading, 200L)
            assertEquals("0", speed.text.toString())
            assertTrue("No synthetic value or missing-speed flash: $writes", writes.isEmpty())
            controller.destroy()
        }
        assertEquals("800", cardBinding.txtRpmCard.text.toString())
        assertEquals("800", performanceBinding.txtRpmPerf.text.toString())
    }

    @Test fun homePresentationCallbacksReachOnlySelectedOwnerAndKeepPayloads() = instrumentation.runOnMainSync {
        // Exercise the real presentation entry points without starting shared hardware services.
        val dashboard = HomeDashboardCoordinator()
        val active = HomeDashboardCoordinator::class.java.getDeclaredField("activeDashboard").apply { isAccessible = true }
        val owners = List(3) { RecordingDashboard(View(instrumentation.targetContext)) }
        val telemetry = TelemetryUiState(rpm = 1800, speed = 42)
        val weather = WeatherUiState(tempStr = "15°", sourceLabel = "CAN")
        owners.forEachIndexed { selected, owner ->
            val before = owners.map { it.telemetryCalls to it.weatherCalls }
            active.set(dashboard, owner)
            invoke(dashboard, "actualizarRpmVisual", arrayOf(TelemetryUiState::class.java), telemetry)
            invoke(dashboard, "onWeatherUiStateChanged", arrayOf(WeatherUiState::class.java), weather)
            invoke(dashboard, "aplicarValoresSweep", arrayOf(Int::class.javaPrimitiveType!!, Int::class.javaObjectType), 3200, null)
            assertSame(telemetry, owner.lastTelemetry)
            assertSame(weather, owner.lastWeather)
            assertEquals(3200 to null, owner.lastSweep)
            owners.forEachIndexed { index, other ->
                val expectedDelta = if (index == selected) 1 else 0
                assertEquals(before[index].first + expectedDelta, other.telemetryCalls)
                assertEquals(before[index].second + expectedDelta, other.weatherCalls)
            }
        }
        active.set(dashboard, null)
        invoke(dashboard, "onWeatherUiStateChanged", arrayOf(WeatherUiState::class.java), weather)
    }

    @Test fun classicOwnsGpsCanPriorityIncludingValidZeroAndGpsFallback() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val owner = TestOwner()
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
        val presentation: HomeDashboardPresentation = controller
        try {
            controller.bindShell()
            assertSame(binding.root, presentation.root)
            controller.onGpsSpeed(20)
            assertEquals("20", speed(binding.classicSpeedometer))
            presentation.renderTelemetry(TelemetryUiState(speed = 0), 100L)
            controller.onGpsSpeed(40)
            assertEquals("0", speed(binding.classicSpeedometer))
            presentation.renderTelemetry(TelemetryUiState(speed = null), 200L)
            assertEquals("40", speed(binding.classicSpeedometer))
            presentation.renderSweep(3000, 90)
            assertEquals("40", speed(binding.classicSpeedometer))
            presentation.renderTelemetry(TelemetryUiState(speed = 42), 300L)
            assertEquals("42", speed(binding.classicSpeedometer))
            presentation.setSpeedUnit(false)
            assertEquals("26", speed(binding.classicSpeedometer))
            assertTrue(binding.classicSpeedometer.contentDescription.toString().contains("millas"))
            presentation.onGpsSpeed(50)
            assertEquals("26", speed(binding.classicSpeedometer))
            presentation.renderTelemetry(TelemetryUiState(speed = null), 400L)
            assertEquals("31", speed(binding.classicSpeedometer))
            presentation.onGpsSpeed(null)
            assertEquals("--", speed(binding.classicSpeedometer))
        } finally {
            presentation.destroy()
            owner.lifecycleScope.cancel()
        }
    }

    @Test fun classicRepeatedWeatherAvoidsWritesAndContractPreservesMotionLifecycle() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val owner = TestOwner()
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
        val presentation: HomeDashboardPresentation = controller
        try {
            controller.bindShell()
            val weather = WeatherUiState(tempStr = "15°", cityName = "Madrid", sourceLabel = "API")
            presentation.renderWeather(weather)
            var writes = 0
            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes++ }
                override fun afterTextChanged(s: Editable?) {}
            }
            listOf(binding.classicWeatherCard.txtWeatherTemperature, binding.classicWeatherCard.txtWeatherDescription, binding.classicWeatherCard.txtWeatherCity, binding.classicWeatherCard.txtWeatherSource)
                .forEach { it.addTextChangedListener(watcher) }
            repeat(20) { presentation.renderWeather(weather) }
            assertEquals(0, writes)
            presentation.renderWeather(weather.copy(sourceLabel = "CAN", sourceColor = Color.CYAN, staleAlpha = 0.62f))
            assertEquals(1, writes)
            assertEquals(Color.CYAN, binding.classicWeatherCard.txtWeatherSource.currentTextColor)
            assertEquals(0.62f, binding.classicWeatherCard.txtWeatherTemperature.alpha, 0f)
            val motion = ClassicSpeedometerView::class.java.getDeclaredField("motionActive").apply { isAccessible = true }
            presentation.start()
            assertTrue(motion.getBoolean(binding.classicSpeedometer))
            presentation.pause()
            assertFalse(motion.getBoolean(binding.classicSpeedometer))
            presentation.resume()
            assertTrue(motion.getBoolean(binding.classicSpeedometer))
        } finally {
            presentation.destroy()
            owner.lifecycleScope.cancel()
        }
    }

    private fun speed(view: ClassicSpeedometerView): String =
        (ClassicSpeedometerView::class.java.getDeclaredField("state").apply { isAccessible = true }
            .get(view) as ClassicSpeedometerState).displayText

    private fun invoke(dashboard: HomeDashboardCoordinator, name: String, types: Array<Class<*>>, vararg values: Any?) {
        HomeDashboardCoordinator::class.java.getDeclaredMethod("$name\$app", *types).apply { isAccessible = true }.invoke(dashboard, *values)
    }

    private class RecordingDashboard(override val root: View) : HomeDashboardPresentation {
        override val dashboardType = "classic"
        override val frameSection = "classic"
        override fun bindShell() {}
        var telemetryCalls = 0
        var weatherCalls = 0
        var lastTelemetry: TelemetryUiState? = null
        var lastWeather: WeatherUiState? = null
        var lastSweep: Pair<Int, Int?>? = null
        override fun onGpsSpeed(speedKmh: Int?) {}
        override fun setSpeedUnit(inKm: Boolean) {}
        override fun renderTelemetry(state: TelemetryUiState, nowMs: Long) { telemetryCalls++; lastTelemetry = state }
        override fun renderWeather(state: WeatherUiState) { weatherCalls++; lastWeather = state }
        override fun renderSweep(rpm: Int, speed: Int?) { lastSweep = rpm to speed }
    }
    private class TestOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }
}
