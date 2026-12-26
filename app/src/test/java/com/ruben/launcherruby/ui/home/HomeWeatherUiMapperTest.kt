package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.weather.WeatherManager.WeatherState
import com.ruben.launcherruby.features.weather.WeatherStateFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HomeWeatherUiMapperTest {
    @Test fun emptyWeatherIsNotAZeroDegreeSunnyApiReading() {
        val empty = HomeWeatherUiMapper.map(WeatherState())
        assertEquals("--°", empty.tempStr)
        assertEquals("--", empty.textoCorto)
        assertEquals("Sin datos", empty.weatherDesc)
        assertEquals("--", empty.sourceLabel)
        assertEquals(R.drawable.ic_weather_cloudy, empty.iconRes)
        assertEquals(0xCC121212.toInt(), empty.backgroundColor)
    }

    @Test fun zeroDegreeCanIsValidWithoutInventingAWeatherCondition() {
        val can = HomeWeatherUiMapper.map(WeatherStateFactory.fromCanbus(0, WeatherState(), false))
        assertEquals("0°", can.tempStr)
        assertEquals("0°C", can.textoCorto)
        assertEquals("Vehículo", can.sourceLabel)
        assertEquals("Sin datos del tiempo", can.weatherDesc)
        assertEquals(R.drawable.ic_weather_cloudy, can.iconRes)
        val api = HomeWeatherUiMapper.map(WeatherStateFactory.fromApi(0, "☀️", 0, "Madrid", false, 123L))
        assertEquals("0°", api.tempStr)
        assertEquals("Tiempo", api.sourceLabel)
        assertEquals("Soleado", api.weatherDesc)
    }

    @Test
    fun preservesAllPresentationFieldsWithoutRebuildingDisplayTextOrEmoji() {
        val state = WeatherState(
            temperatura = 59, tempCelsius = 15, unidad = "°F",
            emoji = "custom", textoCorto = "59°F", weathercode = 48,
            fuenteCanbus = true, stale = true, fromCache = true, cityName = "Madrid"
        )

        assertEquals(
            WeatherUiState(
                tempStr = "59°", emoji = "custom", iconRes = R.drawable.ic_weather_fog,
                staleAlpha = 0.62f, textoCorto = "59°F", weatherDesc = "Niebla · guardado",
                sourceLabel = "Último dato", sourceColor = 0xFFFFAB40.toInt(),
                backgroundColor = 0xCC121212.toInt(), cityName = "Madrid"
            ),
            HomeWeatherUiMapper.map(state)
        )
    }

    @Test
    fun preservesSourcePriorityForEveryCanStaleAndCacheCombination() {
        val cases = listOf(
            SourceCase(false, false, false, "Tiempo", 0x66FFFFFF),
            SourceCase(false, false, true, "Último dato", 0xFFFFAB40.toInt()),
            SourceCase(false, true, false, "Último dato", 0xFFFFAB40.toInt()),
            SourceCase(false, true, true, "Último dato", 0xFFFFAB40.toInt()),
            SourceCase(true, false, false, "Vehículo", 0xFF4CAF50.toInt()),
            SourceCase(true, false, true, "Último dato", 0xFFFFAB40.toInt()),
            SourceCase(true, true, false, "Último dato", 0xFFFFAB40.toInt()),
            SourceCase(true, true, true, "Último dato", 0xFFFFAB40.toInt())
        )
        cases.forEach { case ->
            val ui = HomeWeatherUiMapper.map(WeatherState(
                fuenteCanbus = case.can, stale = case.stale, fromCache = case.cache,
                weathercode = 0, tempCelsius = 0
            ))
            assertEquals(case.toString(), case.label, ui.sourceLabel)
            assertEquals(case.toString(), case.color, ui.sourceColor)
            assertEquals(if (case.stale) 0.62f else 1f, ui.staleAlpha, 0f)
            assertEquals(if (case.stale) "Soleado · guardado" else "Soleado", ui.weatherDesc)
        }
    }

    @Test
    fun backgroundThresholdsUseCelsiusForBothDisplayUnitsIncludingBoundaries() {
        listOf(
            -5 to 0xE00A1A30.toInt(), 14 to 0xE00A1A30.toInt(),
            15 to 0xCC121212.toInt(), 25 to 0xCC121212.toInt(),
            26 to 0xE02B1208.toInt()
        ).forEach { (celsius, expectedColor) ->
            val fahrenheit = celsius * 9 / 5 + 32
            val c = HomeWeatherUiMapper.map(WeatherState(
                temperatura = celsius, tempCelsius = celsius,
                unidad = "°C", textoCorto = "${celsius}°C"
            ))
            val f = HomeWeatherUiMapper.map(WeatherState(
                temperatura = fahrenheit, tempCelsius = celsius,
                unidad = "°F", textoCorto = "${fahrenheit}°F"
            ))
            assertEquals(expectedColor, c.backgroundColor)
            assertEquals(expectedColor, f.backgroundColor)
            assertEquals("${fahrenheit}°", f.tempStr)
            assertEquals("${fahrenheit}°F", f.textoCorto)
        }
    }

    @Test
    fun weatherConditionsKeepTheirDescriptionsIconsAndUnknownFallback() {
        val conditions = listOf(
            Triple(listOf(0), "Soleado", R.drawable.ic_weather_sunny),
            Triple(listOf(1, 2, 3), "Nubes", R.drawable.ic_weather_partly_cloudy),
            Triple(listOf(45, 48), "Niebla", R.drawable.ic_weather_fog),
            Triple(listOf(51, 53, 55, 80, 81), "Lluvia ligera", R.drawable.ic_weather_rain),
            Triple(listOf(82), "Chubascos fuertes", R.drawable.ic_weather_rain),
            Triple(listOf(56, 57, 66, 67), "Lluvia helada", R.drawable.ic_weather_rain),
            Triple(listOf(61, 63, 65), "Lluvia", R.drawable.ic_weather_rain),
            Triple(listOf(71, 73, 75, 77, 85, 86), "Nieve", R.drawable.ic_weather_snow),
            Triple(listOf(95, 96, 99), "Tormenta", R.drawable.ic_weather_thunderstorm),
            Triple(listOf(97), "Tormenta fuerte", R.drawable.ic_weather_thunderstorm),
            Triple(listOf(-1), "Sin datos del tiempo", R.drawable.ic_weather_cloudy),
            Triple(listOf(1234), "Tiempo", R.drawable.ic_weather_cloudy)
        )
        conditions.forEach { (codes, description, icon) ->
            codes.forEach { code ->
                val ui = HomeWeatherUiMapper.map(WeatherState(weathercode = code, tempCelsius = 0))
                assertEquals(description, ui.weatherDesc)
                assertEquals(icon, ui.iconRes)
            }
        }
    }

    @Test
    fun aSourceColorOnlyChangeProducesADistinctStateWithoutRetainingPreviousInput() {
        val live = WeatherState(fuenteCanbus = true, fromCache = false, tempCelsius = 0)
        val first = HomeWeatherUiMapper.map(live)
        val cached = HomeWeatherUiMapper.map(live.copy(fromCache = true))

        assertEquals(
            first.copy(sourceLabel = "Último dato", sourceColor = 0xFFFFAB40.toInt()),
            cached
        )
        assertNotEquals(first, cached)
        assertEquals(first, HomeWeatherUiMapper.map(live))
    }

    private data class SourceCase(
        val can: Boolean, val stale: Boolean, val cache: Boolean,
        val label: String, val color: Int
    )
}
