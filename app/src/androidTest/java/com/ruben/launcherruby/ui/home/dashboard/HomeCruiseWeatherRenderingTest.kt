package com.ruben.launcherruby.ui.home.dashboard

import android.text.Editable
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.WeatherUiState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCruiseWeatherRenderingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun sharedOemBluetoothStateIsNotOverwrittenByWeatherOrSafetyRendering() = withPanel { binding, panel ->
        val connected = com.ruben.launcherruby.ui.home.telemetry.HomeStatusIconsState(null,
            com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState.CONNECTED)
        panel.renderStatusIcons(connected)
        val bluetooth = requireNotNull(binding.iconBtCruise.drawable)
        panel.renderStatusIcons(connected.copy(wifiConnected = true, gpsEnabled = true))
        assertSame(bluetooth, binding.iconBtCruise.drawable)
        assertEquals(android.graphics.Color.WHITE, binding.iconWifiCruise.imageTintList!!.defaultColor)
        assertEquals(android.graphics.Color.WHITE, binding.iconGpsCruise.imageTintList!!.defaultColor)
        assertEquals(android.graphics.Color.WHITE, binding.iconBtCruise.imageTintList!!.defaultColor)
        panel.onWeatherUi(WeatherUiState())
        panel.setSafetyMode(true)
        assertEquals(android.graphics.Color.WHITE, binding.iconBtCruise.imageTintList!!.defaultColor)
        panel.renderStatusIcons(connected.copy(bluetooth = com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState.OFF))
        assertEquals(0x40FFFFFF, binding.iconBtCruise.imageTintList!!.defaultColor)
    }

    @Test fun sourceColorOnlyChangeRepaintsWithoutChangingLabelsOrAlpha() = withPanel { binding, panel ->
        val live = WeatherUiState(tempStr = "25°", weatherDesc = "Nubes", cityName = "Madrid",
            sourceLabel = "Vehículo", sourceColor = 0xFF4CAF50.toInt(), staleAlpha = 1f)
        panel.onWeatherUi(live)
        assertEquals(live.sourceColor, binding.txtWeatherSourceCruise.currentTextColor)

        // CAN remains the label while fromCache can change only the source color.
        val cached = live.copy(sourceColor = 0xFFFFAB40.toInt())
        panel.onWeatherUi(cached)
        assertEquals(cached.sourceColor, binding.txtWeatherSourceCruise.currentTextColor)
        assertPresentation(binding, cached)
        panel.onWeatherUi(live)
        assertEquals(live.sourceColor, binding.txtWeatherSourceCruise.currentTextColor)
        assertPresentation(binding, live)
    }

    @Test fun duplicatePresentationSkipsTextWritesAndChangedWeatherStillRenders() = withPanel { binding, panel ->
        var writes = 0
        binding.txtWeatherTempCruise.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes++ }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val first = WeatherUiState(tempStr = "20°", weatherDesc = "Nubes", cityName = "Madrid",
            sourceLabel = "Tiempo", sourceColor = 0x66FFFFFF)
        panel.onWeatherUi(first)
        assertEquals(1, writes)
        repeat(20) { panel.onWeatherUi(first) }
        assertEquals(1, writes)
        panel.onWeatherUi(first.copy(sourceColor = 0xFFFFAB40.toInt()))
        assertEquals(1, writes)
        val changed = first.copy(tempStr = "68°", weatherDesc = "Nubes · guardado", cityName = "Toledo",
            sourceLabel = "Último dato", staleAlpha = 0.62f, sourceColor = 0xFFFFAB40.toInt())
        panel.onWeatherUi(changed)
        assertEquals(2, writes)
        assertPresentation(binding, changed)
        repeat(20) { panel.onWeatherUi(changed) }
        assertEquals(2, writes)
    }

    private fun assertPresentation(binding: ActivityHomePerformanceBinding, state: WeatherUiState) {
        assertEquals(state.tempStr, binding.txtWeatherTempCruise.text.toString())
        assertEquals(state.weatherDesc, binding.txtWeatherDescCruise.text.toString())
        assertEquals(state.cityName, binding.txtWeatherCityCruise.text.toString())
        assertEquals(state.sourceLabel, binding.txtWeatherSourceCruise.text.toString())
        assertEquals(state.sourceColor, binding.txtWeatherSourceCruise.currentTextColor)
        assertEquals(state.staleAlpha, binding.cruiseWeatherStripPerf.alpha, 0f)
    }

    private fun withPanel(test: (ActivityHomePerformanceBinding, HomeCruisePanelController) -> Unit) {
        instrumentation.runOnMainSync {
            val app = instrumentation.targetContext.applicationContext
            val music = MusicManager(app, ProfilePrefsManager(app))
            try {
                val context = ContextThemeWrapper(app, R.style.Theme_LauncherRuby)
                val binding = ActivityHomePerformanceBinding.inflate(LayoutInflater.from(context))
                test(binding, HomeCruisePanelController(binding, music))
            } finally { music.liberar() }
        }
    }
}
