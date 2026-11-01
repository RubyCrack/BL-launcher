package com.ruben.launcherruby.ui.home.dashboard

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.theme.HomeArtworkAccentPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCardWeatherRenderingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Fixture(val binding: ActivityHomeCardBinding) {
        val views = HomeViews()
        var refreshes = 0
        var mapActions = 0
        val controller = HomeCardDashboardController(binding, views,
            onWeatherRefresh = { refreshes++ }, onMapZoomIn = { mapActions++ },
            onMapZoomOut = { mapActions++ }, onMapVolume = { mapActions++ }, onMapCenter = { mapActions++ })
        init { controller.bindShell() }
    }
    private fun fixture(): Fixture {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        return Fixture(ActivityHomeCardBinding.inflate(LayoutInflater.from(context)))
    }

    @Test fun duplicateWeatherDoesNotRewriteTextAndSourceChangesRemainVisible() {
        instrumentation.runOnMainSync {
            val f = fixture()
            val state = WeatherUiState(textoCorto = "15°", weatherDesc = "Nubes", cityName = "Madrid", sourceLabel = "Tiempo")
            f.controller.renderWeather(state)
            var writes = 0
            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes++ }
                override fun afterTextChanged(s: Editable?) {}
            }
            listOf(f.binding.txtTiempoDock, f.binding.txtWeatherDesc, f.binding.txtWeatherCity, f.binding.txtTempSourceLabel)
                .forEach { it.addTextChangedListener(watcher) }
            repeat(20) { f.controller.renderWeather(state) }
            assertEquals(0, writes)
            f.controller.renderWeather(state.copy(sourceLabel = "Vehículo", sourceColor = Color.CYAN, staleAlpha = 0.62f))
            assertEquals(1, writes)
            assertEquals("Vehículo", f.binding.txtTempSourceLabel.text.toString())
            assertEquals(Color.CYAN, f.binding.txtTempSourceLabel.currentTextColor)
            assertEquals(0.62f, f.binding.txtTiempoDock.alpha, 0f)
        }
    }

    @Test fun weatherProjectionPreservesDockLabelsColorsAlphaAndDisplayUnits() {
        instrumentation.runOnMainSync {
            val f = fixture()
            for ((source, alpha) in listOf("Tiempo" to 1f, "Vehículo" to 1f, "Último dato" to 0.62f, "Vehículo" to 0.62f)) {
                for (temperature in listOf("15°", "59°", "--°")) {
                    val state = WeatherUiState(tempStr = temperature, textoCorto = "☁ $temperature",
                        weatherDesc = if (alpha == 1f) "Nubes" else "Nubes · guardado",
                        sourceLabel = source, sourceColor = Color.CYAN, staleAlpha = alpha,
                        cityName = "Madrid", backgroundColor = 0xCC123456.toInt())
                    f.controller.renderWeather(state)
                    assertEquals(state.textoCorto, f.binding.txtTiempoDock.text.toString())
                    assertSame(f.binding.txtTiempoDock, f.views.txtTiempoDock)
                    assertEquals(state.weatherDesc, f.binding.txtWeatherDesc.text.toString())
                    assertEquals(state.sourceLabel, f.binding.txtTempSourceLabel.text.toString())
                    assertEquals(state.sourceColor, f.binding.txtTempSourceLabel.currentTextColor)
                    assertEquals(state.cityName, f.binding.txtWeatherCity.text.toString())
                    assertEquals(state.staleAlpha, f.binding.txtTiempoDock.alpha, 0f)
                    assertEquals(state.staleAlpha, f.binding.txtWeatherDesc.alpha, 0f)
                    assertEquals(state.backgroundColor, f.binding.weatherWidget.cardBackgroundColor.defaultColor)
                    f.controller.renderWeather(state.copy(sourceColor = Color.YELLOW))
                    assertEquals(Color.YELLOW, f.binding.txtTempSourceLabel.currentTextColor)
                }
            }
        }
    }

    @Test fun artworkChangesRetainLatestWeatherAndRemovingAccentRestoresItsBackground() {
        instrumentation.runOnMainSync {
            val f = fixture()
            val cold = WeatherUiState(textoCorto = "☁ 10°", backgroundColor = 0xCC112244.toInt())
            val green = 0xFF21A878.toInt()
            val purple = 0xFF986ACC.toInt()
            val initial = f.binding.weatherWidget.cardBackgroundColor.defaultColor
            f.controller.updateWeatherSurfaceAccent(green)
            assertEquals(initial, f.binding.weatherWidget.cardBackgroundColor.defaultColor)
            f.controller.renderWeather(cold)
            assertEquals(HomeArtworkAccentPolicy.weatherBackgroundColor(cold.backgroundColor, green),
                f.binding.weatherWidget.cardBackgroundColor.defaultColor)
            val warm = cold.copy(textoCorto = "☀ 30°", weatherDesc = "Despejado · guardado", sourceLabel = "Último dato",
                cityName = "Madrid", staleAlpha = 0.62f, backgroundColor = 0xCC442211.toInt())
            f.controller.renderWeather(warm)
            f.controller.updateWeatherSurfaceAccent(purple)
            assertEquals(HomeArtworkAccentPolicy.weatherBackgroundColor(warm.backgroundColor, purple),
                f.binding.weatherWidget.cardBackgroundColor.defaultColor)
            assertEquals(warm.textoCorto, f.binding.txtTiempoDock.text.toString())
            assertEquals(warm.weatherDesc, f.binding.txtWeatherDesc.text.toString())
            assertEquals(warm.cityName, f.binding.txtWeatherCity.text.toString())
            assertEquals(warm.sourceLabel, f.binding.txtTempSourceLabel.text.toString())
            assertEquals(warm.staleAlpha, f.binding.txtTiempoDock.alpha, 0f)
            assertEquals(0xCC, Color.alpha(f.binding.weatherWidget.cardBackgroundColor.defaultColor))
            f.controller.updateWeatherSurfaceAccent(null)
            assertEquals(warm.backgroundColor, f.binding.weatherWidget.cardBackgroundColor.defaultColor)
        }
    }

    @Test fun weatherRenderingKeepsRefreshActionAndDoesNotInflateMapContent() {
        instrumentation.runOnMainSync {
            val f = fixture()
            f.controller.renderWeather(WeatherUiState())
            f.controller.updateWeatherSurfaceAccent(Color.GREEN)
            assertNotNull(f.binding.stubMapView.parent)
            assertSame(f.binding.iconGps, f.views.iconGps)
            assertNull(f.binding.root.findViewById<android.view.View>(R.id.mapView))
            assertTrue(f.binding.weatherWidget.performClick())
            assertEquals(1, f.refreshes)
            assertEquals(0, f.mapActions)
        }
    }
}
