package com.ruben.launcherruby.utils

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class WeatherManager(
    private val context: Context,
    private val listener: WeatherListener? = null
) {

    interface WeatherListener {
        fun onWeatherChanged(state: WeatherState)
    }

    data class WeatherState(
        val temperatura: Int = 0,
        val emoji: String = "☁️",
        val textoCorto: String = "--",
        val weathercode: Int = 0,
        val unidad: String = "°C"
    )

    private val prefs: SharedPreferences? = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()

    init {
        // Restaurar estado de forma segura tras inicialización
        _state.value = cargarUltimoEstado()
    }

    companion object {
        private const val THROTTLE_MS = 600_000L // 10 minutos
        private const val KEY_LAST_FETCH = "last_weather_fetch"
        private const val KEY_CACHE_TEMP = "weather_cache_temp"
        private const val KEY_CACHE_EMOJI = "weather_cache_emoji"
        private const val KEY_CACHE_TEXTO = "weather_cache_texto"
        private const val KEY_CACHE_CODE = "weather_cache_code"

        fun emojiDeWeathercode(code: Int): String {
            return when (code) {
                0 -> "☀️"
                1, 2, 3 -> "🌤️"
                45, 48 -> "🌫️"
                51, 53, 55 -> "🌦️"
                61, 63, 65 -> "🌧️"
                71, 73, 75 -> "❄️"
                80, 81, 82 -> "🌦️"
                95, 96, 99 -> "⛈️"
                else -> "☁️"
            }
        }

        fun descripcionDeWeathercode(code: Int): String {
            return when (code) {
                0 -> "Despejado"
                1, 2, 3 -> "Parcialmente nublado"
                45, 48 -> "Niebla"
                51, 53, 55 -> "Llovizna"
                61, 63, 65 -> "Lluvia"
                71, 73, 75 -> "Nieve"
                80, 81, 82 -> "Chubascos"
                95, 96, 99 -> "Tormenta"
                else -> "Nublado"
            }
        }
    }

    private var ultimaActualizacion: Long
        get() = prefs?.getLong(KEY_LAST_FETCH, 0L) ?: 0L
        set(v) { prefs?.edit()?.putLong(KEY_LAST_FETCH, v)?.apply() }

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        val ahora = System.currentTimeMillis()
        if (!ignorarThrottle && (ahora - ultimaActualizacion < THROTTLE_MS)) {
            Log.d("WeatherManager", "Ignorando petición por throttle: ${(THROTTLE_MS - (ahora - ultimaActualizacion)) / 1000}s restantes")
            return
        }

        Log.d("WeatherManager", "Pidiendo clima para: $lat, $lon")
        scope.launch {
            if (!isActive) return@launch
            try {
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                }

                val responseCode = conn.responseCode
                Log.d("WeatherManager", "Respuesta API: $responseCode")

                if (responseCode == 200) {
                    val response = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(response)
                    val current = json.getJSONObject("current_weather")

                    val temp = current.getDouble("temperature").toInt()
                    val code = current.getInt("weathercode")

                    val useFahrenheit = prefs?.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
                    val displayTemp = if (useFahrenheit) (temp * 9 / 5) + 32 else temp
                    val displayUnit = if (useFahrenheit) "°F" else "°C"

                    val newState = WeatherState(
                        temperatura = displayTemp,
                        emoji = emojiDeWeathercode(code),
                        textoCorto = "$displayTemp$displayUnit",
                        weathercode = code,
                        unidad = displayUnit
                    )

                    guardarEstadoEnCache(newState)
                    ultimaActualizacion = System.currentTimeMillis()
                    if (isActive) {
                        _state.value = newState
                        Log.d("WeatherManager", "Clima actualizado: ${newState.textoCorto}")
                        withContext(Dispatchers.Main) {
                            listener?.onWeatherChanged(newState)
                        }
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error al obtener clima: $e")
            }
        }
    }

    fun pedirConPrefs(ignorarThrottle: Boolean = false) {
        val lat = (prefs?.getSafeFloat(Prefs.Key.LAT_DEFAULT, Prefs.Default.LAT_DEFAULT) ?: Prefs.Default.LAT_DEFAULT).toDouble()
        val lon = (prefs?.getSafeFloat(Prefs.Key.LON_DEFAULT, Prefs.Default.LON_DEFAULT) ?: Prefs.Default.LON_DEFAULT).toDouble()
        pedir(lat, lon, ignorarThrottle)
    }

    fun liberar() {
        // ADVERTENCIA: Llamar siempre al destruir la Activity para evitar fugas de memoria (leaks).
        scope.cancel()
    }

    private fun guardarEstadoEnCache(state: WeatherState) {
        prefs?.edit()?.apply {
            putInt(KEY_CACHE_TEMP, state.temperatura)
            putString(KEY_CACHE_EMOJI, state.emoji)
            putString(KEY_CACHE_TEXTO, state.textoCorto)
            putInt(KEY_CACHE_CODE, state.weathercode)
            apply()
        }
    }

    private fun cargarUltimoEstado(): WeatherState {
        val p = prefs ?: return WeatherState()
        return WeatherState(
            temperatura = p.getInt(KEY_CACHE_TEMP, 0),
            emoji = p.getString(KEY_CACHE_EMOJI, "☁️") ?: "☁️",
            textoCorto = p.getString(KEY_CACHE_TEXTO, "--") ?: "--",
            weathercode = p.getInt(KEY_CACHE_CODE, 0)
        )
    }
}