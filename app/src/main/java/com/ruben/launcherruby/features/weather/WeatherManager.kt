package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import android.content.Context
import android.location.Location
import android.location.Geocoder
import android.content.SharedPreferences
import java.util.Locale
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
 * WeatherManager v4.6 — Geocoder-Async Edition
 *
 * FIXES v4.6:
 *
 * FIX-GEOCODER-ASYNC: Geocoder.getFromLocation() reemplazado por coroutine con
 *   withTimeoutOrNull(3_000L) en ioDispatcher. En el AC8257 con GMS parcheado
 *   (head units chinas con GMS stub parcial), getFromLocation() puede bloquear
 *   el hilo Binder del sistema indefinidamente — no 5s sino hasta el timeout
 *   del Binder (~20s). Con un pool de IO limitado (4-8 hilos Kotlin), bloquear
 *   un slot durante el Geocoder congela peticiones de red concurrentes. El
 *   timeout de 3s limita la espera de la consulta. Como Binder no es interrumpible,
 *   el trabajo se ejecuta en un único hilo dedicado para no bloquear Dispatchers.IO.
 *
 *
 * FIX-STALE-CONDITION: restaurada la condición `||` original en
 *   marcarEstadoActualComoCacheSiViejo(). La versión anterior (&&) no hacía
 *   early-return cuando current.stale==true e isTimestampStale==true, relanzando
 *   scope.launch + publicarEstadoSiCambia en cada fallo de red aunque el estado
 *   no cambiara. Redundante: coroutines innecesarias en hot-path de error de red.
 *
 * FIX-OFFLINE-PARSE: el rescate de caché offline reemplaza el parsing regex de
 *   texto formateado ("25°C" → regex → 25) por lectura directa de KEY_CACHE_TEMP_C
 *   (Int Celsius puro guardado por guardarEnCache()). El parsing era frágil con
 *   Fahrenheit: "60°F" extraía 60 y lo pasaba como Celsius a convertirTemp(),
 *   produciendo colores de fondo incorrectos en resolveBackgroundColor(). Con la
 *   lectura directa + convertirTemp(), la conversión de unidad es siempre correcta.
 *
 * FIXES v4.4 sobre v4.3:
 *
 * FIX-ASYNC-INIT: la carga inicial de caché, unidad y timestamps se ejecuta en
 *   ioDispatcher. Las peticiones esperan una barrera interna antes de validar
 *   el throttle, evitando lecturas de SharedPreferences desde el hilo llamador
 *   y evitando que una caché tardía pise una respuesta nueva.
 *
 * FIX-PROFILE-UNIT: la temperatura API se persiste también en Celsius y la
 *   unidad se mantiene en memoria. Al cambiar de perfil o volver de Ajustes,
 *   el estado visible se reconstruye con la unidad actual sin pedir de nuevo
 *   a la API ni consultar preferencias en cada actualización CANbus.
 *
 * FIX-MEMORY-THROTTLE: validarPeticion() compara timestamps en memoria,
 *   inicializados desde preferencias y actualizados al registrar intentos y
 *   respuestas correctas.
 *
 * Mantenidas las correcciones anteriores de cancelación, caché y OkHttp.
 */
class WeatherManager(
    context: Context,
    // FIX-C2/C3 (completado): ProfilePrefsManager recibido por constructor para compartir
    // la MISMA instancia que CarTelemetryManager/MusicManager (HomeViewModel/MainActivity).
    // Antes WeatherManager creaba la suya con ProfilePrefsManager(appContext): tras un
    // setActiveProfile() en la instancia compartida, la suya quedaba con el perfil viejo
    // y leía UNIDAD_TEMP/LAT_DEFAULT/LON_DEFAULT (claves perfiladas) del perfil equivocado.
    private val profilePrefs: ProfilePrefsManager,
    private val ioDispatcher: CoroutineDispatcher   = DispatcherProvider.io,
    private val mainDispatcher: CoroutineDispatcher = DispatcherProvider.main
) {

    // El estado se publica EXCLUSIVAMENTE por [state] (StateFlow). El antiguo WeatherListener era
    // un segundo canal que ningún consumidor llegó a cablear (todos colectan el flow) → eliminado.

    data class WeatherState(
        val temperatura: Int     = 0,
        val emoji: String        = "☁️",
        val textoCorto: String   = "--",
        val weathercode: Int     = 0,
        val unidad: String       = "°C",
        val fuenteCanbus: Boolean = false,
        val updatedAtMs: Long     = 0L,
        val stale: Boolean        = false,
        val fromCache: Boolean    = false,
        val cityName: String      = "--",
        // Temperatura canónica en Celsius, independiente de la unidad de display. La UI debe
        // usar ESTO (no `temperatura`) para lógica por umbrales: `temperatura` puede venir en °F
        // y romper comparaciones pensadas en °C (p.ej. el color de fondo del widget).
        val tempCelsius: Int      = 0
    )

    private val appContext: Context        = context.applicationContext
    private val prefs: SharedPreferences? = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    private var scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()

    private var ultimoEstadoApi: WeatherState? = null
    @Volatile private var ultimaTempApiCelsius: Int? = null
    @Volatile private var ultimaTempCanbusVista: Int? = null
    @Volatile private var usarFahrenheit = false
    @Volatile private var ultimaConsultaOkMs = 0L
    @Volatile private var ultimoIntentoMs = 0L

    private val consultaEnCurso = AtomicBoolean(false)
    private val inicializacion = CompletableDeferred<Unit>()

    @Volatile private var lastGpsCoordinates: WeatherLocationPolicy.Coordinates? = null
    @Volatile private var lastFetchCoordinates: WeatherLocationPolicy.Coordinates? = null

    // Caché de ciudad por celda gruesa (~1 km). El geocoder es el eslabón lento y propenso a
    // colgarse del AC8257 (FIX-GEOCODER-ASYNC); con esto solo se invoca al cambiar de celda, y
    // si falla se reutiliza la última ciudad buena en lugar de borrarla a "--". Solo se toca dentro
    // de la consulta en curso, serializada por consultaEnCurso → sin concurrencia real.
    private var cachedCityName: String? = null
    private var cachedCityLatKey = Double.NaN
    private var cachedCityLngKey = Double.NaN

    // Flag para bloquear reconstrucción del scope tras liberar() definitivo.
    private val liberado = AtomicBoolean(false)

    init {
        scope.launch {
            try {
                cargarPreferenciasIniciales()
            } finally {
                inicializacion.complete(Unit)
            }
        }
    }

    companion object {
        data class WeatherSnapshot(
            val available: Boolean,
            val tempText: String = "--",
            val emoji: String = "☁️",
            val updatedAtMs: Long = 0L,
            val stale: Boolean = false
        )

        private const val URL_TEMPLATE     = "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current_weather=true"
        private const val THROTTLE_MS      = 900_000L
        private const val STALE_AFTER_MS   = 3_600_000L
        private const val KEY_LAST_FETCH   = "last_weather_fetch"
        private const val KEY_LAST_ATTEMPT = "last_weather_attempt"
        private const val KEY_CACHE_TEMP   = "weather_cache_temp"
        private const val KEY_CACHE_TEMP_C = "weather_cache_temp_celsius"
        private const val KEY_CACHE_EMOJI  = "weather_cache_emoji"
        private const val KEY_CACHE_TEXTO  = "weather_cache_texto"
        private const val KEY_CACHE_CODE   = "weather_cache_code"
        private const val KEY_CACHE_UNIT   = "weather_cache_unit"
        private const val KEY_CACHE_CITY   = "weather_cache_city"

        private val HTTP_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        // Delegado a WeatherFormat (pura/testeable); se mantiene aquí por compatibilidad de API.
        fun emojiDeWeathercode(code: Int): String = WeatherFormat.emojiDeWeathercode(code)

        fun cachedSnapshot(context: Context): WeatherSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            if (!prefs.contains(KEY_CACHE_TEMP) && !prefs.contains(KEY_CACHE_TEMP_C)) {
                return WeatherSnapshot(available = false)
            }
            val updatedAt = prefs.getLong(KEY_LAST_FETCH, 0L)
            val tempText = if (prefs.contains(KEY_CACHE_TEMP_C)) {
                val temp = prefs.getInt(KEY_CACHE_TEMP_C, 0)
                "$temp°C"
            } else {
                val temp = prefs.getInt(KEY_CACHE_TEMP, 0)
                val unit = prefs.getString(KEY_CACHE_UNIT, "°C") ?: "°C"
                "$temp$unit"
            }
            return WeatherSnapshot(
                available = true,
                tempText = tempText,
                emoji = prefs.getString(KEY_CACHE_EMOJI, "☁️") ?: "☁️",
                updatedAtMs = updatedAt,
                stale = isWeatherTimestampStale(updatedAt)
            )
        }

        private fun isWeatherTimestampStale(timestampMs: Long): Boolean =
            WeatherPolicy.isStale(System.currentTimeMillis(), timestampMs, STALE_AFTER_MS)
    }

    private data class CachedWeather(val tempCelsius: Int, val state: WeatherState)

    private fun convertirTemp(celsius: Int): Pair<Int, String> =
        WeatherFormat.aDisplay(celsius, usarFahrenheit)

    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (liberado.get()) return
        if (tempCanbus == null) {
            ultimaTempCanbusVista = null
            val fallback = ultimoEstadoApi ?: return
            if (_state.value != fallback) {
                scope.launch(mainDispatcher) {
                    _state.value = fallback
                }
            }
            return
        }

        // FIX-CANBUS-SPAM: Prevenir encolar decenas de Runnables por segundo en el Main Thread.
        if (ultimaTempCanbusVista == tempCanbus) return
        ultimaTempCanbusVista = tempCanbus

        val nuevo = crearEstadoCanbus(tempCanbus)

        if (_state.value == nuevo) return

        scope.launch(mainDispatcher) {
            _state.value = nuevo
        }
    }

    fun actualizarPosicionGps(location: Location) {
        val coordinates = WeatherLocationPolicy.Coordinates(location.latitude, location.longitude)
        lastGpsCoordinates = coordinates
        val prevFetch = lastFetchCoordinates ?: return

        // Si nos hemos movido > 10km
        if (WeatherLocationPolicy.hasMovedBeyond(coordinates, prevFetch, 10_000f)) {
            val ahora = System.currentTimeMillis()
            val ultimaActividad = maxOf(ultimaConsultaOkMs, ultimoIntentoMs)
            // Throttle de 5 minutos (300,000 ms) para GPS
            if (ahora - ultimaActividad > 300_000L) {
                pedir(coordinates.latitude, coordinates.longitude, ignorarThrottle = true)
            }
        }
    }

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        if (liberado.get()) return

        // FIX-SCOPE-GUARD: reconstruir solo si no se ha liberado definitivamente
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + ioDispatcher)

        scope.launch {
            inicializacion.await()
            refrescarPreferenciasInterno()
            if (!isActive || !validarPeticion(ignorarThrottle)) return@launch
            registrarIntento()
            try {
                realizarConsultaOkHttp(HTTP_CLIENT, lat, lon)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
                marcarEstadoActualComoCacheSiViejo()
            } finally {
                consultaEnCurso.set(false)
            }
        }
    }

    private fun validarPeticion(ignorarThrottle: Boolean): Boolean {
        val ahora = System.currentTimeMillis()
        // Decisión temporal pura en WeatherPolicy; el CAS de "consulta en curso" (concurrencia)
        // se queda aquí porque es estado, no política.
        if (!WeatherPolicy.puedePedir(ahora, ultimaConsultaOkMs, ultimoIntentoMs, THROTTLE_MS, ignorarThrottle)) return false
        if (!consultaEnCurso.compareAndSet(false, true)) return false

        return true
    }

    private fun marcarEstadoActualComoCacheSiViejo() {
        val current = _state.value

        // Si arrancamos sin conexión (estado vacío), intentamos rescatar de disco.
        // Leemos directamente KEY_CACHE_TEMP_C (valor Celsius raw guardado por guardarEnCache())
        // en lugar de parsear el texto formateado: evita ambigüedad Fahrenheit/Celsius y es O(1).
        if (current == WeatherState()) {
            val p = prefs ?: return
            if (p.contains(KEY_CACHE_TEMP_C)) {
                val tempCelsius = p.getInt(KEY_CACHE_TEMP_C, 0)
                val emoji       = p.getString(KEY_CACHE_EMOJI, "☁️") ?: "☁️"
                val city        = p.getString(KEY_CACHE_CITY, "--") ?: "--"
                val (displayTemp, displayUnit) = convertirTemp(tempCelsius)
                val rescued = WeatherState(
                    temperatura  = displayTemp,
                    emoji        = emoji,
                    textoCorto   = "Offline",
                    unidad       = displayUnit,
                    stale        = true,
                    fromCache    = true,
                    cityName     = city,
                    tempCelsius  = tempCelsius
                )
                scope.launch(mainDispatcher) {
                    publicarEstadoSiCambia(rescued)
                }
            }
            // Con o sin caché en disco, no hay nada más que marcar como stale.
            return
        }

        // FIX-CONDITION: restaurar || original.
        // Con &&, si current.stale==true e isTimestampStale==true, la condición
        // no hace early-return y relanza scope.launch + publicarEstadoSiCambia
        // en cada fallo de red, aunque publicarEstadoSiCambia tenga su propio
        // guardia de igualdad — se lanzan coroutines redundantes innecesariamente.
        // La condición original || es correcta: sale si no hay datos, si los datos
        // son recientes, O si ya están marcados como stale (nada nuevo que hacer).
        if (!isTimestampStale(ultimaConsultaOkMs) || current.stale) return

        val staleState = current.copy(stale = true, fromCache = true)
        scope.launch(mainDispatcher) {
            publicarEstadoSiCambia(staleState)
        }
    }

    /** Lee coordenadas y valida el throttle dentro del scope de IO. */
    fun pedirConPrefs(ignorarThrottle: Boolean = false) {
        if (liberado.get()) return

        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + ioDispatcher)

        scope.launch {
            inicializacion.await()
            refrescarPreferenciasInterno()
            if (!isActive || !validarPeticion(ignorarThrottle)) return@launch
            registrarIntento()

            val gps = lastGpsCoordinates
            if (gps != null) {
                ejecutarPeticion(gps.latitude, gps.longitude)
                return@launch
            }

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
            ejecutarPeticion(lat, lon)
        }
    }

    private suspend fun ejecutarPeticion(lat: Double, lon: Double) {
        try {
            realizarConsultaOkHttp(HTTP_CLIENT, lat, lon)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
            marcarEstadoActualComoCacheSiViejo()
        } finally {
            consultaEnCurso.set(false)
        }
    }

    fun refrescarPreferencias() {
        if (liberado.get()) return
        scope.launch {
            inicializacion.await()
            refrescarPreferenciasInterno()
        }
    }

    private suspend fun refrescarPreferenciasInterno() {
        val nuevaUnidadFahrenheit =
            profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        if (nuevaUnidadFahrenheit == usarFahrenheit) return

        usarFahrenheit = nuevaUnidadFahrenheit
        withContext(mainDispatcher) {
            reaplicarUnidadActual()
        }
    }

    private suspend fun realizarConsultaOkHttp(client: OkHttpClient, lat: Double, lon: Double) {
        // La temperatura es el dato primario: se pide PRIMERO y no espera al geocoder (lento y
        // propenso a colgarse). Si la red falla, ni siquiera geocodificamos (antes se geocodificaba
        // y se descartaba el resultado en ese caso).
        val url     = String.format(java.util.Locale.US, URL_TEMPLATE, lat, lon)
        val request = Request.Builder().url(url).build()
        val rawData = ejecutarConsultaAsync(client, request).getOrThrow()
        if (!scope.isActive) return
        lastFetchCoordinates = WeatherLocationPolicy.Coordinates(lat, lon)

        val city = resolverCiudad(lat, lon)
        val newState = crearEstadoApi(
            tempCelsius = rawData.tempCelsius,
            emoji = emojiDeWeathercode(rawData.weatherCode),
            weathercode = rawData.weatherCode,
            cityName = city
        )

        guardarEnCache(rawData.tempCelsius, newState)
        withContext(mainDispatcher) {
            aplicarNuevoEstadoApi(rawData.tempCelsius, newState)
        }
    }

    /**
     * Ciudad para unas coordenadas. Cachea por celda gruesa (~1 km): si no se ha cambiado de celda
     * y ya hay una ciudad buena, NO se invoca el geocoder. Si el geocoder falla/expira, se reutiliza
     * la última ciudad conocida en lugar de borrarla a "--".
     */
    private suspend fun resolverCiudad(lat: Double, lon: Double): String {
        val latKey = redondear2(lat)
        val lonKey = redondear2(lon)
        val cached = cachedCityName
        if (cached != null && latKey == cachedCityLatKey && lonKey == cachedCityLngKey) {
            return cached
        }

        val resolved = geocodificarCiudad(lat, lon)
        if (resolved != null) {
            cachedCityName = resolved
            cachedCityLatKey = latKey
            cachedCityLngKey = lonKey
            return resolved
        }
        // Geocoder caído: mantener la última ciudad buena; "--" solo si nunca tuvimos una.
        return cached ?: "--"
    }

    /**
     * FIX-GEOCODER-ASYNC: Geocoder.getFromLocation() es bloqueante. En el AC8257 con GMS parcheado
     * puede bloquear el hilo Binder hasta el timeout del sistema (~20s). withTimeoutOrNull(3s)
     * limita la espera, mientras el dispatcher dedicado evita bloquear el pool de IO. Devuelve null
     * (no "--") ante timeout/fallo/vacío para que resolverCiudad pueda caer a la última conocida.
     */
    private suspend fun geocodificarCiudad(lat: Double, lon: Double): String? =
        try {
            withTimeoutOrNull(3_000L) {
                withContext(WeatherGeocoderDispatcher.dispatcher) {
                    val geocoder = Geocoder(appContext, Locale.getDefault())
                    @Suppress("DEPRECATION")
                    val addresses: List<android.location.Address>? =
                        geocoder.getFromLocation(lat, lon, 1)
                    addresses?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
                }
            } ?: run {
                Log.w("WeatherManager", "Geocoder timeout (>3s) — manteniendo última ciudad")
                null
            }
        } catch (e: Exception) {
            Log.e("WeatherManager", "Geocoder failed: ${e.message}")
            null
        }

    private fun redondear2(v: Double): Double = Math.round(v * 100.0) / 100.0

    private suspend fun ejecutarConsultaAsync(client: OkHttpClient, request: Request): WeatherFetchResult =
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

    private fun reanudarConRespuesta(
        continuation: CancellableContinuation<WeatherFetchResult>,
        response: Response
    ) {
        response.use {
            val reading = if (it.isSuccessful) {
                parsearRespuestaClima(it)?.let { parsed -> WeatherReading(parsed.first, parsed.second) }
            } else {
                null
            }
            val result = WeatherFetchResult.fromHttp(it.isSuccessful, reading)
            if (continuation.isActive) continuation.resume(result)
        }
    }

    private fun parsearRespuestaClima(response: Response): Pair<Int, Int>? {
        return runCatching {
            response.body?.byteStream()?.let { stream -> analizarStreamJson(stream) }
        }.getOrNull()
    }

    private fun analizarStreamJson(inputStream: InputStream): Pair<Int, Int>? {
        JsonReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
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

    private fun extraerValoresClima(reader: JsonReader): Pair<Int, Int>? {
        // temp nullable: si la respuesta trae el objeto current_weather pero SIN campo
        // "temperature" (parcial/malformada), devolvemos null en vez de un 0 °C que se
        // trataría como lectura válida y se cachearía. weathercode sí tolera ausencia (0 =
        // despejado), porque open-meteo siempre lo incluye junto a la temperatura.
        var temp: Int? = null
        var code = 0
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                // Math.round (no toInt): toInt trunca hacia cero → 20.7 °C se mostraba como
                // 20°, y en negativos -3.6 °C como -3° (debería ser -4°). Redondear al grado
                // más cercano corrige hasta ~1° de sesgo en cada lectura.
                "temperature" -> temp = try { Math.round(reader.nextDouble()).toInt() } catch (e: Exception) { null }
                "weathercode" -> code = try { reader.nextInt() }            catch (e: Exception) { 0 }
                else          -> reader.skipValue()
            }
        }
        reader.endObject()
        return temp?.let { Pair(it, code) }
    }

    private fun aplicarNuevoEstadoApi(tempCelsius: Int, newState: WeatherState) {
        ultimaTempApiCelsius = tempCelsius
        ultimoEstadoApi = newState

        if (!_state.value.fuenteCanbus) {
            _state.value = newState
        } else {
            val actual     = _state.value
            val actualizado = actual.copy(emoji = newState.emoji, weathercode = newState.weathercode, cityName = newState.cityName)
            if (actualizado != actual) {
                _state.value = actualizado
            }
        }
    }

    private fun registrarIntento() {
        val now = System.currentTimeMillis()
        ultimoIntentoMs = now
        prefs?.edit { putLong(KEY_LAST_ATTEMPT, now) }
    }

    private fun guardarEnCache(tempCelsius: Int, newState: WeatherState) {
        val now = System.currentTimeMillis()
        ultimaConsultaOkMs = now
        ultimoIntentoMs = now
        prefs?.edit {
            putLong(KEY_LAST_FETCH,    now)
            putLong(KEY_LAST_ATTEMPT,  now)
            putInt(KEY_CACHE_TEMP,     newState.temperatura)
            putInt(KEY_CACHE_TEMP_C,   tempCelsius)
            putString(KEY_CACHE_EMOJI, newState.emoji)
            putString(KEY_CACHE_TEXTO, newState.textoCorto)
            putInt(KEY_CACHE_CODE,     newState.weathercode)
            putString(KEY_CACHE_UNIT,  newState.unidad)
            putString(KEY_CACHE_CITY,  newState.cityName)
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

    private suspend fun cargarPreferenciasIniciales() {
        usarFahrenheit =
            profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        ultimaConsultaOkMs = prefs?.getLong(KEY_LAST_FETCH, 0L) ?: 0L
        ultimoIntentoMs = prefs?.getLong(KEY_LAST_ATTEMPT, 0L) ?: 0L
        val cached = cargarUltimoEstado()

        withContext(mainDispatcher) {
            cached?.let {
                ultimaTempApiCelsius = it.tempCelsius
                ultimoEstadoApi = it.state
            }

            val current = _state.value
            val next = when {
                current.fuenteCanbus -> crearEstadoCanbus(ultimaTempCanbusVista ?: return@withContext)
                cached != null && current == WeatherState() -> cached.state
                else -> null
            }
            publicarEstadoSiCambia(next)
        }
    }

    private fun cargarUltimoEstado(): CachedWeather? {
        val p = prefs ?: return null
        if (!p.contains(KEY_CACHE_TEMP) && !p.contains(KEY_CACHE_TEMP_C)) return null

        val tempCelsius = if (p.contains(KEY_CACHE_TEMP_C)) {
            p.getInt(KEY_CACHE_TEMP_C, 0)
        } else {
            val oldTemp = p.getInt(KEY_CACHE_TEMP, 0)
            val oldUnit = p.getString(KEY_CACHE_UNIT, "°C")
            if (oldUnit == "°F") WeatherFormat.fahrenheitACelsius(oldTemp) else oldTemp
        }
        val (displayTemp, displayUnit) = convertirTemp(tempCelsius)
        val state = WeatherState(
            temperatura  = displayTemp,
            emoji        = p.getString(KEY_CACHE_EMOJI, "☁️") ?: "☁️",
            textoCorto   = "$displayTemp$displayUnit",
            weathercode  = p.getInt(KEY_CACHE_CODE, 0),
            unidad       = displayUnit,
            fuenteCanbus = false,
            updatedAtMs  = ultimaConsultaOkMs,
            stale        = isTimestampStale(ultimaConsultaOkMs),
            fromCache    = true,
            cityName     = p.getString(KEY_CACHE_CITY, "--") ?: "--",
            tempCelsius  = tempCelsius
        )
        return CachedWeather(tempCelsius, state)
    }

    private fun reaplicarUnidadActual() {
        val apiTemp = ultimaTempApiCelsius
        if (apiTemp != null) {
            val base = ultimoEstadoApi ?: WeatherState()
            ultimoEstadoApi = crearEstadoApi(apiTemp, base.emoji, base.weathercode, base.cityName)
        }

        val next = ultimaTempCanbusVista?.let(::crearEstadoCanbus) ?: ultimoEstadoApi
        publicarEstadoSiCambia(next)
    }

    private fun crearEstadoApi(tempCelsius: Int, emoji: String, weathercode: Int, cityName: String): WeatherState {
        val (displayTemp, displayUnit) = convertirTemp(tempCelsius)
        val now = System.currentTimeMillis()
        return WeatherState(
            temperatura = displayTemp,
            emoji = emoji,
            textoCorto = "$displayTemp$displayUnit",
            weathercode = weathercode,
            unidad = displayUnit,
            fuenteCanbus = false,
            updatedAtMs = now,
            stale = false,
            fromCache = false,
            cityName = cityName,
            tempCelsius = tempCelsius
        )
    }

    private fun crearEstadoCanbus(tempCelsius: Int): WeatherState {
        val base = ultimoEstadoApi ?: _state.value
        val (displayTemp, displayUnit) = convertirTemp(tempCelsius)
        return WeatherState(
            temperatura = displayTemp,
            emoji = base.emoji,
            textoCorto = "$displayTemp$displayUnit",
            weathercode = base.weathercode,
            unidad = displayUnit,
            fuenteCanbus = true,
            updatedAtMs = base.updatedAtMs,
            stale = base.stale,
            fromCache = base.fromCache,
            tempCelsius = tempCelsius
        )
    }

    private fun isTimestampStale(timestampMs: Long): Boolean =
        isWeatherTimestampStale(timestampMs)

    private fun publicarEstadoSiCambia(newState: WeatherState?) {
        if (newState == null || _state.value == newState) return
        _state.value = newState
    }
}
