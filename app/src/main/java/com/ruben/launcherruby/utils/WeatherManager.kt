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
    private val listener: WeatherListener? = null,
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.io,
    private val mainDispatcher: CoroutineDispatcher = DispatcherProvider.main
) {

    fun interface WeatherListener {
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

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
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
            scope.launch(mainDispatcher) {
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

        scope.launch(mainDispatcher) {
            _state.value = nuevo
            listener?.onWeatherChanged(nuevo)
        }
    }

    // ── Fuente API ────────────────────────────────────────────────────────

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        if (!validarPeticion(ignorarThrottle)) return

        scope.launch {
            if (!scope.isActive) {
                consultaEnCurso.set(false)
                return@launch
            }
            try {
                realizarConsultaApi(lat, lon)
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error al obtener clima: $e")
            } finally {
                consultaEnCurso.set(false)
            }
        }
    }

    private fun validarPeticion(ignorarThrottle: Boolean): Boolean {
        val ultimaAct = prefs?.getLong(KEY_LAST_FETCH, 0L) ?: 0L
        val ahora = System.currentTimeMillis()
        if (!ignorarThrottle && (ahora - ultimaAct < THROTTLE_MS)) return false

        if (!consultaEnCurso.compareAndSet(false, true)) {
            Log.d("WeatherManager", "pedir() ignorada: consulta ya en curso")
            return false
        }
        return true
    }

    private suspend fun realizarConsultaApi(lat: Double, lon: Double) {
        val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
        }

        try {
            if (conn.responseCode == 200) {
                val response = conn.inputStream.bufferedReader().use { it.readText() }
                procesarRespuestaApi(response)
            }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun procesarRespuestaApi(response: String) {
        val current = JSONObject(response).getJSONObject("current_weather")
        val temp = current.getDouble("temperature").toInt()
        val code = current.getInt("weathercode")

        val (displayTemp, displayUnit) = convertirTemp(temp)

        val newState = WeatherState(
            temperatura = displayTemp,
            emoji = emojiDeWeathercode(code),
            textoCorto = "$displayTemp$displayUnit",
            weathercode = code,
            unidad = displayUnit,
            fuenteCanbus = false
        )

        if (scope.isActive) {
            withContext(mainDispatcher) {
                aplicarNuevoEstadoApi(newState)
                guardarEnCache(newState)
            }
        }
    }

    private fun aplicarNuevoEstadoApi(newState: WeatherState) {
        ultimoEstadoApi = newState

        if (!_state.value.fuenteCanbus) {
            _state.value = newState
            listener?.onWeatherChanged(newState)
        } else {
            val actual = _state.value
            val actualizado = actual.copy(
                emoji = newState.emoji,
                weathercode = newState.weathercode
            )
            if (actualizado != actual) {
                _state.value = actualizado
                listener?.onWeatherChanged(actualizado)
            }
        }
    }

    private fun guardarEnCache(newState: WeatherState) {
        prefs?.edit()?.apply {
            putLong(KEY_LAST_FETCH, System.currentTimeMillis())
            putInt(KEY_CACHE_TEMP, newState.temperatura)
            putString(KEY_CACHE_EMOJI, newState.emoji)
            putString(KEY_CACHE_TEXTO, newState.textoCorto)
            putInt(KEY_CACHE_CODE, newState.weathercode)
            apply()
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