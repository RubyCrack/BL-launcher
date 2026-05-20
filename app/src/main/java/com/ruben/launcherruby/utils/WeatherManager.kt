package com.ruben.launcherruby.utils

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class WeatherManager(
    context: Context,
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
        val unidad: String = "°C",
        // true = temperatura viene del CANbus del coche; false = viene de la API
        val fuenteCanbus: Boolean = false
    )

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences? = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()

    // Último estado procedente de la API (se guarda para restaurarlo si el coche
    // se apaga y deja de enviar CANbus)
    private var ultimoEstadoApi: WeatherState? = null

    init {
        _state.value = cargarUltimoEstado()
    }

    companion object {
        private const val THROTTLE_MS    = 600_000L   // 10 minutos
        private const val KEY_LAST_FETCH = "last_weather_fetch"
        private const val KEY_CACHE_TEMP  = "weather_cache_temp"
        private const val KEY_CACHE_EMOJI = "weather_cache_emoji"
        private const val KEY_CACHE_TEXTO = "weather_cache_texto"
        private const val KEY_CACHE_CODE  = "weather_cache_code"

        fun emojiDeWeathercode(code: Int): String = when (code) {
            0            -> "☀️"
            1, 2, 3      -> "🌤️"
            45, 48       -> "🌫️"
            51, 53, 55   -> "🌦️"
            61, 63, 65   -> "🌧️"
            71, 73, 75   -> "❄️"
            80, 81, 82   -> "🌦️"
            95, 96, 99   -> "⛈️"
            else         -> "☁️"
        }
    }

    // ── Fuente CANbus ─────────────────────────────────────────────────────
    /**
     * Llamado desde HomeActivity cada vez que llega una temperatura válida
     * del CANbus. Actualiza el estado con prioridad sobre la API:
     * el emoji y el weathercode se toman del último estado de la API (si existe)
     * para no perder la info meteorológica, pero la cifra mostrada es la del coche.
     *
     * Si [tempCanbus] es null significa que el CANbus ha dejado de enviar datos
     * (timeout) y se restaura el último estado de la API.
     */
    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (tempCanbus == null) {
            // CANbus perdido → volver a la API si tenemos datos en caché
            val fallback = ultimoEstadoApi ?: return
            scope.launch(Dispatchers.Main) {
                _state.value = fallback
                listener?.onWeatherChanged(fallback)
            }
            return
        }

        val useFahrenheit = prefs?.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        val displayTemp   = if (useFahrenheit) (tempCanbus * 9 / 5) + 32 else tempCanbus
        val displayUnit   = if (useFahrenheit) "°F" else "°C"

        // Reutilizamos emoji y weathercode de la API para mostrar condición atmosférica
        // aunque la cifra sea la del sensor del coche
        val base = ultimoEstadoApi ?: _state.value

        val nuevo = WeatherState(
            temperatura   = displayTemp,
            emoji         = base.emoji,
            textoCorto    = "$displayTemp$displayUnit",
            weathercode   = base.weathercode,
            unidad        = displayUnit,
            fuenteCanbus  = true
        )

        // Evitar emisiones redundantes (el CANbus llega a ~1 Hz)
        if (_state.value == nuevo) return

        scope.launch(Dispatchers.Main) {
            _state.value = nuevo
            listener?.onWeatherChanged(nuevo)
        }
    }

    // ── Fuente API ────────────────────────────────────────────────────────

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        val ultimaAct = prefs?.getLong(KEY_LAST_FETCH, 0L) ?: 0L
        val ahora     = System.currentTimeMillis()
        if (!ignorarThrottle && (ahora - ultimaAct < THROTTLE_MS)) return

        scope.launch {
            if (!isActive) return@launch
            try {
                val url  = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod  = "GET"
                    connectTimeout = 8000
                    readTimeout    = 8000
                }

                if (conn.responseCode == 200) {
                    val response = conn.inputStream.bufferedReader().use { it.readText() }
                    val current  = JSONObject(response).getJSONObject("current_weather")

                    val temp = current.getDouble("temperature").toInt()
                    val code = current.getInt("weathercode")

                    val useFahrenheit = prefs?.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
                    val displayTemp   = if (useFahrenheit) (temp * 9 / 5) + 32 else temp
                    val displayUnit   = if (useFahrenheit) "°F" else "°C"

                    val newState = WeatherState(
                        temperatura  = displayTemp,
                        emoji        = emojiDeWeathercode(code),
                        textoCorto   = "$displayTemp$displayUnit",
                        weathercode  = code,
                        unidad       = displayUnit,
                        fuenteCanbus = false
                    )

                    if (isActive) {
                        withContext(Dispatchers.Main) {
                            // Guardamos siempre el estado API para poder restaurarlo
                            ultimoEstadoApi = newState

                            // Solo actualizamos el estado visible si NO hay CANbus activo
                            // (si hay CANbus, seguirá mostrando la temp del coche, pero
                            //  refrescamos el emoji/weathercode de fondo)
                            if (!_state.value.fuenteCanbus) {
                                _state.value = newState
                                listener?.onWeatherChanged(newState)
                            } else {
                                // CANbus activo: actualizar emoji/condición sin tocar la cifra
                                val actual = _state.value
                                val actualizado = actual.copy(
                                    emoji       = newState.emoji,
                                    weathercode = newState.weathercode
                                )
                                if (actualizado != actual) {
                                    _state.value = actualizado
                                    listener?.onWeatherChanged(actualizado)
                                }
                            }

                            prefs?.edit()?.apply {
                                putLong(KEY_LAST_FETCH, System.currentTimeMillis())
                                putInt(KEY_CACHE_TEMP,   newState.temperatura)
                                putString(KEY_CACHE_EMOJI, newState.emoji)
                                putString(KEY_CACHE_TEXTO, newState.textoCorto)
                                putInt(KEY_CACHE_CODE,   newState.weathercode)
                                apply()
                            }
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

    fun liberar() { scope.cancel() }

    private fun cargarUltimoEstado(): WeatherState {
        val p = prefs ?: return WeatherState()
        return WeatherState(
            temperatura  = p.getInt(KEY_CACHE_TEMP, 0),
            emoji        = p.getString(KEY_CACHE_EMOJI, "☁️") ?: "☁️",
            textoCorto   = p.getString(KEY_CACHE_TEXTO, "--") ?: "--",
            weathercode  = p.getInt(KEY_CACHE_CODE, 0),
            fuenteCanbus = false   // al arrancar siempre empezamos con la caché de API
        )
    }
}