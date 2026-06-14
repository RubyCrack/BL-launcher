package com.ruben.launcherruby.features.weather

/**
 * Lógica PURA de formato del clima (sin Android, sin estado, sin IO): conversión de unidad,
 * texto corto y mapeo de weathercode a emoji.
 *
 * Se extrae de [WeatherManager] para poder testearla en la JVM. La conversión C↔F y la
 * back-conversión F→C de la caché legacy son aritmética entera con pérdida — exactamente el
 * tipo de cosa que rompía en silencio (colores de fondo por unidad mal convertida, audit
 * FIX-OFFLINE-PARSE) y que un test fija de una vez. Comportamiento idéntico al anterior.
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

    /** Emoji + descripción de un weathercode. Fuente ÚNICA: antes el emoji vivía aquí y la
     *  descripción en HomeViewModel, dos `when` paralelos que ya divergían en el bucketing. */
    data class Condicion(val emoji: String, val descripcion: String)

    /** Condición para el weathercode de open-meteo (WMO). Códigos desconocidos → nube/"Tiempo". */
    fun condicionDeWeathercode(code: Int): Condicion = when (code) {
        0            -> Condicion("☀️", "Soleado")
        1, 2, 3      -> Condicion("🌤️", "Nubes")
        45, 48       -> Condicion("🌫️", "Niebla")
        51, 53, 55   -> Condicion("🌦️", "Lluvia ligera")
        61, 63, 65   -> Condicion("🌧️", "Lluvia")
        71, 73, 75   -> Condicion("❄️", "Nieve")
        80, 81, 82   -> Condicion("🌦️", "Lluvia ligera")
        95, 96, 99   -> Condicion("⛈️", "Tormenta")
        else         -> Condicion("☁️", "Tiempo")
    }

    /** Emoji para el weathercode. Se mantiene por compatibilidad; deriva de [condicionDeWeathercode]. */
    fun emojiDeWeathercode(code: Int): String = condicionDeWeathercode(code).emoji
}
