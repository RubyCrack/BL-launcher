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
 * WeatherManager v4.2 — Attempt-Throttle + Network-Failure Backoff Edition
 *
 * FIXES v4.1:
 *
 * FIX-OKHTTP-SHUTDOWN: liberar() cancelaba el scope pero dejaba vivo el
 * OkHttpClient con su ConnectionPool y su ExecutorService interno. En el AC8257
 * con 1-2GB RAM, el pool de OkHttp mantiene hasta 5 conexiones y 5 threads de
 * dispatcher activos en background indefinidamente. En una app de launcher que
 * puede reiniciarse múltiples veces (perfil Papa → Ruben → Papa...), esto
 * acumulaba threads huérfanos en cada ciclo. Añadido shutdown() controlado del
 * dispatcher y eviction del pool en liberar().
 *
 * FIX-SAFE-FLOAT: getSafeFloat eliminado de aquí. Ahora se usa la extensión
 * centralizada en Extensions.kt que además implementa fallback de parseo String
 * para claves que puedan haber sido escritas como String en versiones antiguas.
 *
 * FIX-SCOPE-GUARD: pedirConPrefs() y pedir() comprobaban `scope.isActive` antes
 * de lanzar la coroutine, pero si el scope estaba cancelado (liberar() llamado
 * antes de una petición diferida), lo reconstruían sin ningún guard. Ahora la
 * reconstrucción del scope también comprueba que el cliente OkHttp no haya sido
 * liberado, evitando peticiones de red tras un liberar() definitivo.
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

    // FIX-OKHTTP-SHUTDOWN: referencia nullable para poder nullificar tras liberar()
    // y evitar que un scope reconstruido use un cliente cerrado.
    private var okHttpClient: OkHttpClient? = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // Flag para bloquear reconstrucción del scope tras liberar() definitivo.
    private val liberado = AtomicBoolean(false)

    init {
        _state.value = cargarUltimoEstado()
    }

    companion object {
        private const val URL_TEMPLATE    = "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current_weather=true"
        private const val THROTTLE_MS     = 900_000L
        private const val KEY_LAST_FETCH   = "last_weather_fetch"
        private const val KEY_LAST_ATTEMPT = "last_weather_attempt"
        private const val KEY_CACHE_TEMP   = "weather_cache_temp"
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
        val useFahrenheit = profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        return if (useFahrenheit) Pair((celsius * 9 / 5) + 32, "°F") else Pair(celsius, "°C")
    }

    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (tempCanbus == null) {
            val fallback = ultimoEstadoApi ?: return
            if (_state.value != fallback) {
                scope.launch(mainDispatcher) {
                    _state.value = fallback
                    listener?.onWeatherChanged(fallback)
                }
            }
            return
        }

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

        val client = okHttpClient ?: run {
            consultaEnCurso.set(false)
            return
        }

        scope.launch {
            if (!isActive) { consultaEnCurso.set(false); return@launch }
            try {
                realizarConsultaOkHttp(client, lat, lon)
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

        // FIX-ATTEMPT-THROTTLE (v4.2): si la red falla, también se limita el
        // siguiente intento. Antes solo se guardaba KEY_LAST_FETCH al éxito,
        // permitiendo ráfagas de reintentos con WiFi débil o API no disponible.
        if (!ignorarThrottle && (ahora - ultimaActividad < THROTTLE_MS)) return false
        if (!consultaEnCurso.compareAndSet(false, true)) return false

        p?.edit { putLong(KEY_LAST_ATTEMPT, ahora) }
        return true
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
        prefs?.edit {
            val now = System.currentTimeMillis()
            putLong(KEY_LAST_FETCH,    now)
            putLong(KEY_LAST_ATTEMPT,  now)
            putInt(KEY_CACHE_TEMP,     newState.temperatura)
            putString(KEY_CACHE_EMOJI, newState.emoji)
            putString(KEY_CACHE_TEXTO, newState.textoCorto)
            putInt(KEY_CACHE_CODE,     newState.weathercode)
        }
    }

    fun pedirConPrefs(ignorarThrottle: Boolean = false) {
        val p = prefs
        val lat = p?.getSafeCoordinate(
            Prefs.Key.LAT_DEFAULT,
            Prefs.Key.LAT_DEFAULT_STR,
            Prefs.Default.LAT_DEFAULT
        ) ?: Prefs.Default.LAT_DEFAULT.toDouble()
        val lon = p?.getSafeCoordinate(
            Prefs.Key.LON_DEFAULT,
            Prefs.Key.LON_DEFAULT_STR,
            Prefs.Default.LON_DEFAULT
        ) ?: Prefs.Default.LON_DEFAULT.toDouble()
        pedir(lat, lon, ignorarThrottle)
    }

    /**
     * FIX-OKHTTP-SHUTDOWN v4.1:
     *
     * La versión anterior cancelaba el scope pero dejaba el OkHttpClient activo.
     * El ConnectionPool de OkHttp mantiene por defecto hasta 5 conexiones abiertas
     * y su Dispatcher mantiene un ExecutorService con threads de background
     * indefinidamente. En el AC8257 con 1-2GB RAM, cada ciclo de vida del launcher
     * (recreate, cambio de perfil, rotación de configuración) dejaba un conjunto
     * de threads huérfanos. Tras 3-4 ciclos el sistema podía llegar a 15-20 threads
     * de OkHttp en background consumiendo RAM y compitiendo por CPU.
     *
     * Ahora liberar():
     * 1. Marca el flag `liberado` para bloquear reconstrucciones futuras del scope.
     * 2. Evict all del ConnectionPool: cierra las conexiones Keep-Alive abiertas.
     * 3. Shutdown del ExecutorService del Dispatcher: termina los threads de red.
     * 4. Nullifica okHttpClient para que pedir() no use un cliente cerrado.
     *
     * Nota: OkHttpClient.dispatcher().cancelAll() cancela llamadas en vuelo antes
     * del shutdown, evitando IllegalStateException del ExecutorService al intentar
     * ejecutar en un pool cerrado.
     */
    fun liberar() {
        liberado.set(true)
        scope.cancel()
        consultaEnCurso.set(false)

        okHttpClient?.let { client ->
            runCatching {
                client.dispatcher.cancelAll()
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
        okHttpClient = null
    }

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
