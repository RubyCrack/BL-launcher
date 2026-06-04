package com.ruben.launcherruby.utils

import android.content.Context
import android.content.SharedPreferences
import android.util.JsonReader
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * WeatherManager v4.3 — IO-Off-UIThread + Unit-Cache Edition
 *
 * FIXES v4.3 sobre v4.2:
 *
 * FIX-IO-OFF-UITHREAD: pedirConPrefs() leía SharedPreferences (I/O) en el
 *   hilo llamador. En la práctica se llama desde el UI thread → StrictMode
 *   violation en builds debug, y potencial ANR en dispositivos lentos con
 *   prefs en almacenamiento emulado (HALs chinos con eMMC lento).
 *   Fix: mover la lectura de coordenadas dentro del scope.launch, después
 *   de validarPeticion(). validarPeticion() sigue en el hilo llamador porque
 *   necesita el AtomicBoolean y el timestamp antes de decidir si lanzar.
 *   Para ello se extrae la lectura de prefs en un helper privado suspendible
 *   que se ejecuta en ioDispatcher.
 *
 * FIX-UNIT-CACHE: cargarUltimoEstado() restauraba la temperatura en cache
 *   pero no la unidad. Al arrancar, WeatherState.unidad siempre era "°C"
 *   hasta la primera llamada a la API, aunque el perfil estuviera en °F.
 *   Esto provocaba un salto visible en el widget de temperatura (p.ej.
 *   "72°C" → "72°F") en el primer refresh si el perfil era Fahrenheit.
 *   Fix: persistir KEY_CACHE_UNIT en guardarEnCache() y restaurarlo en
 *   cargarUltimoEstado() con fallback "°C" para prefs antiguas sin la clave.
 *
 * Mantenidas todas las correcciones de v4.2 (FIX-ATTEMPT-THROTTLE),
 * v4.1 (FIX-OKHTTP-SINGLETON, FIX-SAFE-FLOAT, FIX-SCOPE-GUARD).
 */
class WeatherManager(
    context: Context,
    private val listener: WeatherListener? = null,
    private val ioDispatcher: CoroutineDispatcher   = DispatcherProvider.io,
    private val mainDispatcher: CoroutineDispatcher = DispatcherProvider.main
) {

    fun interface WeatherListener {
        fun onWeatherChanged(state: WeatherState)
    }

    data class WeatherState(
        val temperatura: Int     = 0,
        val emoji: String        = "☁️",
        val textoCorto: String   = "--",
        val weathercode: Int     = 0,
        val unidad: String       = "°C",
        val fuenteCanbus: Boolean = false
    )

    private val appContext: Context        = context.applicationContext
    private val prefs: SharedPreferences? = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val profilePrefs = ProfilePrefsManager(appContext)

    private var scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()

    private var ultimoEstadoApi: WeatherState? = null
    private val consultaEnCurso = AtomicBoolean(false)

    // Flag para bloquear reconstrucción del scope tras liberar() definitivo.
    private val liberado = AtomicBoolean(false)

    init {
        _state.value = cargarUltimoEstado()
    }

    companion object {
        private const val URL_TEMPLATE     = "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current_weather=true"
        private const val THROTTLE_MS      = 900_000L
        private const val KEY_LAST_FETCH   = "last_weather_fetch"
        private const val KEY_LAST_ATTEMPT = "last_weather_attempt"
        private const val KEY_CACHE_TEMP   = "weather_cache_temp"
        private const val KEY_CACHE_EMOJI  = "weather_cache_emoji"
        private const val KEY_CACHE_TEXTO  = "weather_cache_texto"
        private const val KEY_CACHE_CODE   = "weather_cache_code"
        // FIX-UNIT-CACHE (v4.3): nueva clave para persistir la unidad de temperatura.
        private const val KEY_CACHE_UNIT   = "weather_cache_unit"

        private val HTTP_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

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
        val useFahrenheit = profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        return if (useFahrenheit) Pair((celsius * 9 / 5) + 32, "°F") else Pair(celsius, "°C")
    }

    @Volatile private var ultimaTempCanbusVista: Int? = null

    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (tempCanbus == null) {
            ultimaTempCanbusVista = null
            val fallback = ultimoEstadoApi ?: return
            if (_state.value != fallback) {
                scope.launch(mainDispatcher) {
                    _state.value = fallback
                    listener?.onWeatherChanged(fallback)
                }
            }
            return
        }

        // FIX-CANBUS-SPAM: Prevenir encolar decenas de Runnables por segundo en el Main Thread.
        if (ultimaTempCanbusVista == tempCanbus) return
        ultimaTempCanbusVista = tempCanbus

        val (displayTemp, displayUnit) = convertirTemp(tempCanbus)
        val base = ultimoEstadoApi ?: _state.value

        val nuevo = WeatherState(
            temperatura  = displayTemp,
            emoji        = base.emoji,
            textoCorto   = "$displayTemp$displayUnit",
            weathercode  = base.weathercode,
            unidad       = displayUnit,
            fuenteCanbus = true
        )

        if (_state.value == nuevo) return

        scope.launch(mainDispatcher) {
            _state.value = nuevo
            listener?.onWeatherChanged(nuevo)
        }
    }

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        if (liberado.get()) return
        if (!validarPeticion(ignorarThrottle)) return

        // FIX-SCOPE-GUARD: reconstruir solo si no se ha liberado definitivamente
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + ioDispatcher)

        scope.launch {
            if (!isActive) { consultaEnCurso.set(false); return@launch }
            // FIX-LIFECYCLE-ANR: Escritura en ioDispatcher, nunca en Main Thread.
            prefs?.edit { putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()) }
            try {
                realizarConsultaOkHttp(HTTP_CLIENT, lat, lon)
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
            } finally {
                consultaEnCurso.set(false)
            }
        }
    }

    private fun validarPeticion(ignorarThrottle: Boolean): Boolean {
        val p = prefs
        val ahora = System.currentTimeMillis()
        val ultimaOk = p?.getLong(KEY_LAST_FETCH, 0L) ?: 0L
        val ultimoIntento = p?.getLong(KEY_LAST_ATTEMPT, 0L) ?: 0L
        val ultimaActividad = maxOf(ultimaOk, ultimoIntento)

        if (!ignorarThrottle && (ahora - ultimaActividad < THROTTLE_MS)) return false
        if (!consultaEnCurso.compareAndSet(false, true)) return false

        return true
    }

    /**
     * FIX-IO-OFF-UITHREAD (v4.3): lee coordenadas dentro del scope (ioDispatcher),
     * no en el hilo llamador. validarPeticion() sigue ejecutándose en el hilo
     * llamador para que el compareAndSet sea atómico y evitar dobles lanzamientos.
     */
    fun pedirConPrefs(ignorarThrottle: Boolean = false) {
        if (liberado.get()) return
        if (!validarPeticion(ignorarThrottle)) return

        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + ioDispatcher)

        scope.launch {
            if (!isActive) { consultaEnCurso.set(false); return@launch }
            // FIX-LIFECYCLE-ANR: Escritura en ioDispatcher, nunca en Main Thread.
            prefs?.edit { putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()) }
            // I/O de prefs en ioDispatcher, fuera del UI thread.
            val lat = profilePrefs.getCoordinate(
                Prefs.Key.LAT_DEFAULT,
                Prefs.Key.LAT_DEFAULT_STR,
                Prefs.Default.LAT_DEFAULT
            )
            val lon = profilePrefs.getCoordinate(
                Prefs.Key.LON_DEFAULT,
                Prefs.Key.LON_DEFAULT_STR,
                Prefs.Default.LON_DEFAULT
            )
            try {
                realizarConsultaOkHttp(HTTP_CLIENT, lat, lon)
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
            } finally {
                consultaEnCurso.set(false)
            }
        }
    }

    private suspend fun realizarConsultaOkHttp(client: OkHttpClient, lat: Double, lon: Double) {
        val url     = String.format(java.util.Locale.US, URL_TEMPLATE, lat, lon)
        val request = Request.Builder().url(url).build()
        val rawData = ejecutarConsultaAsync(client, request)

        if (rawData != null && scope.isActive) {
            val (displayTemp, displayUnit) = convertirTemp(rawData.first)
            val newState = WeatherState(
                temperatura  = displayTemp,
                emoji        = emojiDeWeathercode(rawData.second),
                textoCorto   = "$displayTemp$displayUnit",
                weathercode  = rawData.second,
                unidad       = displayUnit,
                fuenteCanbus = false
            )

            withContext(mainDispatcher) {
                aplicarNuevoEstadoApi(newState)
                guardarEnCache(newState)
            }
        }
    }

    private suspend fun ejecutarConsultaAsync(client: OkHttpClient, request: Request): Pair<Int, Int>? =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    reanudarConRespuesta(continuation, response)
                }
            })
        }

    private fun reanudarConRespuesta(continuation: CancellableContinuation<Pair<Int, Int>?>, response: Response) {
        response.use {
            val parsed = if (it.isSuccessful) parsearRespuestaClima(it) else null
            if (continuation.isActive) continuation.resume(parsed)
        }
    }

    private fun parsearRespuestaClima(response: Response): Pair<Int, Int>? {
        return runCatching {
            response.body?.byteStream()?.let { stream -> analizarStreamJson(stream) }
        }.getOrNull()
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
            reader.endObject()
        }
        return null
    }

    private fun extraerValoresClima(reader: JsonReader): Pair<Int, Int> {
        var temp = 0
        var code = 0
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "temperature" -> temp = try { reader.nextDouble().toInt() } catch (e: Exception) { 0 }
                "weathercode" -> code = try { reader.nextInt() }            catch (e: Exception) { 0 }
                else          -> reader.skipValue()
            }
        }
        reader.endObject()
        return Pair(temp, code)
    }

    private fun aplicarNuevoEstadoApi(newState: WeatherState) {
        ultimoEstadoApi = newState

        if (!_state.value.fuenteCanbus) {
            _state.value = newState
            listener?.onWeatherChanged(newState)
        } else {
            val actual     = _state.value
            val actualizado = actual.copy(emoji = newState.emoji, weathercode = newState.weathercode)
            if (actualizado != actual) {
                _state.value = actualizado
                listener?.onWeatherChanged(actualizado)
            }
        }
    }

    private fun guardarEnCache(newState: WeatherState) {
        // FIX-LIFECYCLE-ANR: Evitar el bloqueo del Main Thread en onPause()
        // lanzando la escritura de disco (apply encola en QueuedWork) 100% asíncrona.
        scope.launch(ioDispatcher) {
            prefs?.edit {
                val now = System.currentTimeMillis()
                putLong(KEY_LAST_FETCH,    now)
                putLong(KEY_LAST_ATTEMPT,  now)
                putInt(KEY_CACHE_TEMP,     newState.temperatura)
                putString(KEY_CACHE_EMOJI, newState.emoji)
                putString(KEY_CACHE_TEXTO, newState.textoCorto)
                putInt(KEY_CACHE_CODE,     newState.weathercode)
                // FIX-UNIT-CACHE (v4.3): persistir unidad para restaurarla al arrancar.
                putString(KEY_CACHE_UNIT,  newState.unidad)
            }
        }
    }

    /**
     * El OkHttpClient es singleton de proceso. No se cierra aquí porque su
     * dispatcher y connection pool son compartidos por todas las instancias de
     * WeatherManager.
     */
    fun liberar() {
        liberado.set(true)
        scope.cancel()
        consultaEnCurso.set(false)
    }

    private fun cargarUltimoEstado(): WeatherState {
        val p = prefs ?: return WeatherState()
        // FIX-UNIT-CACHE (v4.3): restaurar unidad desde cache.
        // Prefs antiguas sin KEY_CACHE_UNIT devuelven fallback "°C".
        return WeatherState(
            temperatura  = p.getInt(KEY_CACHE_TEMP, 0),
            emoji        = p.getString(KEY_CACHE_EMOJI, "☁️") ?: "☁️",
            textoCorto   = p.getString(KEY_CACHE_TEXTO, "--") ?: "--",
            weathercode  = p.getInt(KEY_CACHE_CODE, 0),
            unidad       = p.getString(KEY_CACHE_UNIT, "°C") ?: "°C",
            fuenteCanbus = false
        )
    }
}