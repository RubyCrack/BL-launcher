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
import java.util.concurrent.atomic.AtomicBoolean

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

    // FIX 2: AtomicBoolean para evitar dos peticiones HTTP simultáneas.
    // Si pedir() se llama dos veces muy seguidas antes de que la primera escriba
    // el timestamp en prefs, ambas pasarían el throttle. El CAS garantiza que
    // solo una entra, igual que en RadarRepository.
    private val consultaEnCurso = AtomicBoolean(false)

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

    // ── Helper de conversión de temperatura ──────────────────────────────
    /**
     * FIX 3: Centraliza la conversión Celsius→Fahrenheit que antes estaba
     * duplicada en actualizarTemperaturaCanbus() y pedir().
     * Retorna el par (valor display, unidad display).
     */
    private fun convertirTemp(celsius: Int): Pair<Int, String> {
        val useFahrenheit = prefs?.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        return if (useFahrenheit) Pair((celsius * 9 / 5) + 32, "°F")
        else Pair(celsius, "°C")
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

        // FIX 3: usar el helper centralizado en lugar de duplicar la lógica
        val (displayTemp, displayUnit) = convertirTemp(tempCanbus)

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

        // FIX 2: CAS atómico — solo una consulta puede estar en curso a la vez.
        // Si pedir() se llama dos veces antes de que la primera termine, la
        // segunda sale aquí sin lanzar una segunda petición HTTP.
        if (!consultaEnCurso.compareAndSet(false, true)) {
            Log.d("WeatherManager", "pedir() ignorada: consulta ya en curso")
            return
        }

        scope.launch {
            if (!isActive) {
                consultaEnCurso.set(false)
                return@launch
            }
            try {
                val url  = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod  = "GET"
                    connectTimeout = 8000
                    readTimeout    = 8000
                }

                // FIX 1: envolver en try/finally para garantizar conn.disconnect()
                // incluso si responseCode lanza o el parseo falla.
                // Antes, un código 4xx/5xx o una excepción de red dejaba el socket
                // del modem de la radio abierto indefinidamente.
                try {
                    if (conn.responseCode == 200) {
                        val response = conn.inputStream.bufferedReader().use { it.readText() }
                        val current  = JSONObject(response).getJSONObject("current_weather")

                        val temp = current.getDouble("temperature").toInt()
                        val code = current.getInt("weathercode")

                        // FIX 3: usar el helper centralizado
                        val (displayTemp, displayUnit) = convertirTemp(temp)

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
                } finally {
                    // FIX 1: siempre cerrar la conexión, independientemente del
                    // código de respuesta o de cualquier excepción de parseo.
                    conn.disconnect()
                }
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error al obtener clima: $e")
            } finally {
                // FIX 2: liberar el guard siempre, incluso si hay excepción
                consultaEnCurso.set(false)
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