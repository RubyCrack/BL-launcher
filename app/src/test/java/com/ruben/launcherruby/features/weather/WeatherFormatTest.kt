package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Tests JVM puros del formato del clima: conversión de unidad, texto y emoji. */
class WeatherFormatTest {

    // ── Conversión Celsius → display ──────────────────────────────────────

    @Test fun aDisplay_celsius_devuelveValorYSimbolo() {
        assertEquals(20 to "°C", WeatherFormat.aDisplay(20, fahrenheit = false))
        assertEquals(-5 to "°C", WeatherFormat.aDisplay(-5, fahrenheit = false))
    }

    @Test fun aDisplay_fahrenheit_convierteCorrectamente() {
        assertEquals(32 to "°F", WeatherFormat.aDisplay(0, fahrenheit = true))
        assertEquals(212 to "°F", WeatherFormat.aDisplay(100, fahrenheit = true))
        assertEquals(68 to "°F", WeatherFormat.aDisplay(20, fahrenheit = true))
        assertEquals(-40 to "°F", WeatherFormat.aDisplay(-40, fahrenheit = true)) // punto de cruce C=F
    }

    // ── Back-conversión legacy F → C (con pérdida por entero) ──────────────

    @Test fun fahrenheitACelsius_puntosConocidos() {
        assertEquals(0, WeatherFormat.fahrenheitACelsius(32))
        assertEquals(100, WeatherFormat.fahrenheitACelsius(212))
        assertEquals(20, WeatherFormat.fahrenheitACelsius(68))
        assertEquals(-40, WeatherFormat.fahrenheitACelsius(-40))
    }

    @Test fun fahrenheitACelsius_truncaPorDivisionEntera() {
        // 70°F = 21.1°C → trunca a 21. Documenta la pérdida histórica esperada.
        assertEquals(21, WeatherFormat.fahrenheitACelsius(70))
    }

    // ── Texto corto ───────────────────────────────────────────────────────

    @Test fun textoCorto_concatenaValorYUnidad() {
        assertEquals("23°C", WeatherFormat.textoCorto(23, "°C"))
        assertEquals("-5°F", WeatherFormat.textoCorto(-5, "°F"))
    }

    // ── Emoji por weathercode ─────────────────────────────────────────────

    @Test fun emoji_mapeaCadaBucket() {
        assertEquals("☀️", WeatherFormat.emojiDeWeathercode(0))
        assertEquals("🌤️", WeatherFormat.emojiDeWeathercode(2))
        assertEquals("🌫️", WeatherFormat.emojiDeWeathercode(48))
        assertEquals("🌦️", WeatherFormat.emojiDeWeathercode(53))
        assertEquals("🌧️", WeatherFormat.emojiDeWeathercode(63))
        assertEquals("❄️", WeatherFormat.emojiDeWeathercode(75))
        assertEquals("🌦️", WeatherFormat.emojiDeWeathercode(81))
        assertEquals("⛈️", WeatherFormat.emojiDeWeathercode(99))
    }

    @Test fun emoji_codigoDesconocido_devuelveNube() {
        assertEquals("☁️", WeatherFormat.emojiDeWeathercode(1234))
        assertEquals("☁️", WeatherFormat.emojiDeWeathercode(-1))
    }

    // ── Condición unificada (emoji + descripción, fuente única) ────────────

    @Test fun condicion_descripcionesPorBucket() {
        assertEquals("Soleado", WeatherFormat.condicionDeWeathercode(0).descripcion)
        assertEquals("Nubes", WeatherFormat.condicionDeWeathercode(3).descripcion)
        assertEquals("Niebla", WeatherFormat.condicionDeWeathercode(48).descripcion)
        assertEquals("Lluvia ligera", WeatherFormat.condicionDeWeathercode(53).descripcion)
        assertEquals("Lluvia helada", WeatherFormat.condicionDeWeathercode(56).descripcion)
        assertEquals("Lluvia helada", WeatherFormat.condicionDeWeathercode(67).descripcion)
        assertEquals("Lluvia", WeatherFormat.condicionDeWeathercode(63).descripcion)
        assertEquals("Nieve", WeatherFormat.condicionDeWeathercode(75).descripcion)
        assertEquals("Nieve", WeatherFormat.condicionDeWeathercode(77).descripcion)
        assertEquals("Nieve", WeatherFormat.condicionDeWeathercode(86).descripcion)
        assertEquals("Lluvia ligera", WeatherFormat.condicionDeWeathercode(81).descripcion)
        assertEquals("Tormenta", WeatherFormat.condicionDeWeathercode(99).descripcion)
        assertEquals("Tiempo", WeatherFormat.condicionDeWeathercode(1234).descripcion)
    }

    @Test fun condicion_incluyeIconoDrawableDeWeathercode() {
        assertEquals(R.drawable.ic_weather_sunny, WeatherFormat.condicionDeWeathercode(0).iconRes)
        assertEquals(R.drawable.ic_weather_partly_cloudy, WeatherFormat.condicionDeWeathercode(2).iconRes)
        assertEquals(R.drawable.ic_weather_fog, WeatherFormat.condicionDeWeathercode(45).iconRes)
        assertEquals(R.drawable.ic_weather_rain, WeatherFormat.condicionDeWeathercode(57).iconRes)
        assertEquals(R.drawable.ic_weather_rain, WeatherFormat.condicionDeWeathercode(66).iconRes)
        assertEquals(R.drawable.ic_weather_snow, WeatherFormat.condicionDeWeathercode(77).iconRes)
        assertEquals(R.drawable.ic_weather_snow, WeatherFormat.condicionDeWeathercode(85).iconRes)
        assertEquals(R.drawable.ic_weather_thunderstorm, WeatherFormat.condicionDeWeathercode(95).iconRes)
        assertEquals(R.drawable.ic_weather_cloudy, WeatherFormat.condicionDeWeathercode(-1).iconRes)
    }

    @Test fun condicion_emojiCoincideConEmojiDeWeathercode() {
        // El emoji deriva de la condición: no pueden divergir.
        listOf(0, 2, 48, 53, 56, 63, 66, 75, 77, 81, 85, 99, 1234).forEach { code ->
            assertEquals(WeatherFormat.emojiDeWeathercode(code), WeatherFormat.condicionDeWeathercode(code).emoji)
        }
    }
}
