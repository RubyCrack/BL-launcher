package com.ruben.launcherruby.utils

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * WeatherManager — fuente única de verdad para temperatura y estado del tiempo.
 *
 * FIX: eliminado el cast redundante .toFloat() sobre Prefs.Default.LAT_DEFAULT
 * y Prefs.Default.LON_DEFAULT. Ambos ya están declarados como Float en Prefs.kt
 * (40.4168f / -3.7038f), así que pasarlos como segundo argumento de prefs.getFloat()
 * no necesita conversión adicional.
 *
 * Antes:
 *   prefs.getFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT.toFloat())
 *                                                                    ^^^^^^^^
 *                                               innecesario: ya es Float
 * Ahora:
 *   prefs.getFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT)
 */
class WeatherManager(
    private val context: Context,
    private val listener: WeatherListener
) {

    interface WeatherListener {
        fun onWeatherChanged(state: WeatherState)
    }

    data class WeatherState(
        val temperatura: Int    = 0,
        val emoji: String       = "🌡️",
        val textoCorto: String  = "",
        val weathercode: Int    = -1,
        val unidad: String      = "C"
    )

    companion object {
        const val THROTTLE_MS = 900_000L   // 15 minutos entre llamadas a la API

        fun emojiDeWeathercode(code: Int): String = when (code) {
            0          -> "☀️"
            1, 2, 3    -> "⛅"
            45, 48     -> "🌫️"
            51, 53, 55 -> "🌧️"
            61, 63, 65 -> "☔"
            71, 73, 75 -> "❄️"
            80, 81, 82 -> "🌦️"
            95, 96, 99 -> "⛈️"
            else       -> "🌡️"
        }
    }

    private val prefs      = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val hiloRed    = HandlerThread("hilo-weather").also { it.start() }
    private val handlerRed = Handler(hiloRed.looper)
    private val handlerUI  = Handler(Looper.getMainLooper())

    private var ultimaActualizacion = 0L
    private var ultimaLat = Double.NaN
    private var ultimaLon = Double.NaN

    // ── API pública ──────────────────────────────────────────────────────────

    /**
     * Solicita el tiempo para las coordenadas dadas.
     * Si lat/lon son NaN, usa las últimas conocidas o las de prefs como fallback.
     * Respeta el throttle de 15 minutos salvo que [forzar] sea true.
     */
    @JvmOverloads
    fun pedir(lat: Double = Double.NaN, lon: Double = Double.NaN, forzar: Boolean = false) {
        // FIX: Prefs.Default.LAT_DEFAULT ya es Float — sin .toFloat() redundante
        val latFinal = when {
            !lat.isNaN()       -> lat
            !ultimaLat.isNaN() -> ultimaLat
            else -> prefs.getFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT).toDouble()
        }
        val lonFinal = when {
            !lon.isNaN()       -> lon
            !ultimaLon.isNaN() -> ultimaLon
            else -> prefs.getFloat(Prefs.Key.LON_DEFAULT, Prefs.Default.LON_DEFAULT).toDouble()
        }

        if (!lat.isNaN()) { ultimaLat = lat; ultimaLon = lon }

        val ahora = System.currentTimeMillis()
        if (!forzar && ahora - ultimaActualizacion < THROTTLE_MS) return
        ultimaActualizacion = ahora

        fetchEnSegundoPlano(latFinal, lonFinal)
    }

    /**
     * Atajo: lee lat/lon directamente de prefs y solicita el tiempo.
     * Útil en onCreate cuando aún no hay fix GPS.
     */
    fun pedirConPrefs(forzar: Boolean = false) {
        // FIX: sin .toFloat() redundante
        val lat = prefs.getFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT).toDouble()
        val lon = prefs.getFloat(Prefs.Key.LON_DEFAULT, Prefs.Default.LON_DEFAULT).toDouble()
        pedir(lat, lon, forzar)
    }

    /** Llamar en onDestroy() para liberar el HandlerThread. */
    fun liberar() = hiloRed.quitSafely()

    // ── Lógica interna ───────────────────────────────────────────────────────

    private fun fetchEnSegundoPlano(lat: Double, lon: Double) {
        handlerRed.post {
            try {
                val unidad      = prefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) ?: "C"
                val paramUnidad = if (unidad == "F") "&temperature_unit=fahrenheit" else ""
                val url         = "https://api.open-meteo.com/v1/forecast" +
                        "?latitude=$lat&longitude=$lon&current_weather=true$paramUnidad"

                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout    = 8_000

                if (conn.responseCode == 200) {
                    val body    = conn.inputStream.bufferedReader().use { it.readText() }
                    val weather = JSONObject(body).getJSONObject("current_weather")
                    val temp    = weather.getDouble("temperature").toInt()
                    val code    = weather.getInt("weathercode")
                    val emoji   = emojiDeWeathercode(code)
                    val simbolo = if (unidad == "F") "°F" else "°C"

                    val state = WeatherState(
                        temperatura = temp,
                        emoji       = emoji,
                        textoCorto  = "$emoji $temp$simbolo",
                        weathercode = code,
                        unidad      = unidad
                    )
                    handlerUI.post { listener.onWeatherChanged(state) }
                }
            } catch (e: Exception) {
                // Reseteamos el timestamp para que el siguiente intento no espere 15 min
                ultimaActualizacion = 0L
                e.printStackTrace()
            }
        }
    }
}