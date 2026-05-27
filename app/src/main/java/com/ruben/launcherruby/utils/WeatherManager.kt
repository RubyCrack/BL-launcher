package com.ruben.launcherruby.utils

import android.content.Context
import android.content.SharedPreferences
import android.util.JsonReader
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream
import java.io.InputStreamReader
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
        val fuenteCanbus: Boolean = false
    )

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences? = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()

    private var ultimoEstadoApi: WeatherState? = null
    private val consultaEnCurso = AtomicBoolean(false)

    init {
        _state.value = cargarUltimoEstado()
    }

    companion object {
        private const val URL_TEMPLATE   = "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current_weather=true"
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

    private fun convertirTemp(celsius: Int): Pair<Int, String> {
        val useFahrenheit = prefs?.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        return if (useFahrenheit) Pair((celsius * 9 / 5) + 32, "°F") else Pair(celsius, "°C")
    }

    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (tempCanbus == null) {
            val fallback = ultimoEstadoApi ?: return
            scope.launch(mainDispatcher) {
                _state.value = fallback
                listener?.onWeatherChanged(fallback)
            }
            return
        }

        val (displayTemp, displayUnit) = convertirTemp(tempCanbus)
        val base = ultimoEstadoApi ?: _state.value

        val nuevo = WeatherState(
            temperatura   = displayTemp,
            emoji         = base.emoji,
            textoCorto    = "$displayTemp$displayUnit",
            weathercode   = base.weathercode,
            unidad        = displayUnit,
            fuenteCanbus  = true
        )

        if (_state.value == nuevo) return

        scope.launch(mainDispatcher) {
            _state.value = nuevo
            listener?.onWeatherChanged(nuevo)
        }
    }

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

        return consultaEnCurso.compareAndSet(false, true)
    }

    private suspend fun realizarConsultaApi(lat: Double, lon: Double) {
        // FIX v3.4.2: pre-construir URL con template para ahorrar presión en el string pool.
        val url = URL(String.format(java.util.Locale.US, URL_TEMPLATE, lat, lon))
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
        }

        try {
            if (conn.responseCode == 200) {
                procesarRespuestaApi(conn.inputStream)
            }
        } finally {
            conn.disconnect()
        }
    }

    // ── Refactorización para SonarQube (Baja Complejidad Cognitiva) ──

    private suspend fun procesarRespuestaApi(inputStream: InputStream) {
        val rawData = withContext(ioDispatcher) {
            analizarStreamJson(inputStream)
        }

        if (rawData != null && scope.isActive) {
            val (displayTemp, displayUnit) = convertirTemp(rawData.first)
            val newState = WeatherState(
                temperatura = displayTemp,
                emoji = emojiDeWeathercode(rawData.second),
                textoCorto = "$displayTemp$displayUnit",
                weathercode = rawData.second,
                unidad = displayUnit,
                fuenteCanbus = false
            )

            withContext(mainDispatcher) {
                aplicarNuevoEstadoApi(newState)
                guardarEnCache(newState)
            }
        }
    }

    private fun analizarStreamJson(inputStream: InputStream): Pair<Int, Int>? {
        JsonReader(InputStreamReader(inputStream, "UTF-8")).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "current_weather") {
                    return extraerValoresClima(reader)
                } else {
                    reader.skipValue()
                }
            }
        }
        return null
    }

    private fun extraerValoresClima(reader: JsonReader): Pair<Int, Int> {
        var temp = 0
        var code = 0
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "temperature" -> temp = reader.nextDouble().toInt()
                "weathercode" -> code = reader.nextInt()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return Pair(temp, code)
    }

    // ───────────────────────────────────────────────────────────────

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
            fuenteCanbus = false
        )
    }
}