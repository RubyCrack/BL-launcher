package com.ruben.launcherruby.features.weather

import androidx.annotation.DrawableRes
import com.ruben.launcherruby.R

/**
 * Lógica PURA de formato del clima (sin Android, sin estado, sin IO): conversión de unidad,
 * texto corto y mapeo de weathercode a emoji/descripción/icono.
 */
object WeatherFormat {

    /** Celsius → unidad de display. Devuelve (valor entero, símbolo "°C"/"°F"). */
    fun aDisplay(celsius: Int, fahrenheit: Boolean): Pair<Int, String> =
        if (fahrenheit) Pair((celsius * 9 / 5) + 32, "°F") else Pair(celsius, "°C")

    /**
     * Fahrenheit entero → Celsius. Solo para migrar cachés viejas guardadas en °F. Con pérdida
     * por división entera, igual que el comportamiento histórico (no redondea).
     */
    fun fahrenheitACelsius(fahrenheit: Int): Int = (fahrenheit - 32) * 5 / 9

    /** Texto corto del widget, p.ej. "23°C". */
    fun textoCorto(displayTemp: Int, unidad: String): String = "$displayTemp$unidad"

    /** Emoji + descripción + icono de un weathercode. Fuente ÚNICA de verdad. */
    data class Condicion(
        val emoji: String,
        val descripcion: String,
        @param:DrawableRes val iconRes: Int = R.drawable.ic_weather_cloudy
    )

    /** Condición para el weathercode de open-meteo (WMO). Códigos desconocidos → nube/"Tiempo". */
    fun condicionDeWeathercode(code: Int): Condicion = when (code) {
        0                      -> Condicion("☀️", "Soleado", R.drawable.ic_weather_sunny)
        1, 2, 3                -> Condicion("🌤️", "Nubes", R.drawable.ic_weather_partly_cloudy)
        45, 48                 -> Condicion("🌫️", "Niebla", R.drawable.ic_weather_fog)
        51, 53, 55             -> Condicion("🌦️", "Lluvia ligera", R.drawable.ic_weather_rain)
        56, 57, 66, 67         -> Condicion("🌧️", "Lluvia helada", R.drawable.ic_weather_rain)
        61, 63, 65             -> Condicion("🌧️", "Lluvia", R.drawable.ic_weather_rain)
        71, 73, 75, 77, 85, 86 -> Condicion("❄️", "Nieve", R.drawable.ic_weather_snow)
        80, 81                 -> Condicion("🌦️", "Lluvia ligera", R.drawable.ic_weather_rain)
        82                     -> Condicion("🌧️", "Chubascos fuertes", R.drawable.ic_weather_rain)
        95, 96, 99             -> Condicion("⛈️", "Tormenta", R.drawable.ic_weather_thunderstorm)
        97                     -> Condicion("⛈️", "Tormenta fuerte", R.drawable.ic_weather_thunderstorm)
        else                   -> Condicion("☁️", "Tiempo", R.drawable.ic_weather_cloudy)
    }

    /** Emoji para el weathercode. Se mantiene por compatibilidad; deriva de [condicionDeWeathercode]. */
    fun emojiDeWeathercode(code: Int): String = condicionDeWeathercode(code).emoji
}
