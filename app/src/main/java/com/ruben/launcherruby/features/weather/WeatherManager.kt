package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import android.content.Context
import android.location.Location
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WeatherManager v4.6 — Geocoder-Async Edition
 *
 * FIXES v4.6:
 *
 * FIX-GEOCODER-ASYNC: Geocoder.getFromLocation() aislado en un executor dedicado
 *   con timeout externo de 3 segundos. En el AC8257 con GMS parcheado
 *   (head units chinas con GMS stub parcial), getFromLocation() puede bloquear
 *   el hilo Binder del sistema indefinidamente — no 5s sino hasta el timeout
 *   del Binder (~20s). Con un pool de IO limitado (4-8 hilos Kotlin), bloquear
 *   un slot durante el Geocoder congela peticiones de red concurrentes. El
 *   timeout limita la espera aunque Binder no coopere con la cancelación. El trabajo
 *   bloqueado queda en un único hilo dedicado y no consume Dispatchers.IO.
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
 * FIX-MEMORY-THROTTLE: el coordinador compara timestamps en memoria,
 *   inicializados desde preferencias y actualizados al registrar intentos y
 *   respuestas correctas.
 *
 * Mantenidas las correcciones anteriores de cancelación, caché y OkHttp.
 */
class WeatherManager internal constructor(
    context: Context,
    // FIX-C2/C3 (completado): ProfilePrefsManager recibido por constructor para compartir
    // la MISMA instancia que CarTelemetryManager/MusicManager (HomeViewModel/MainActivity).
    // Antes WeatherManager creaba la suya con ProfilePrefsManager(appContext): tras un
    // setActiveProfile() en la instancia compartida, la suya quedaba con el perfil viejo
    // y leía UNIDAD_TEMP/LAT_DEFAULT/LON_DEFAULT (claves perfiladas) del perfil equivocado.
    private val profilePrefs: ProfilePrefsManager,
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher,
    private val apiClient: WeatherApiClient,
    private val cityResolver: WeatherCityResolver
) {
    constructor(
        context: Context,
        profilePrefs: ProfilePrefsManager,
        ioDispatcher: CoroutineDispatcher = DispatcherProvider.io,
        mainDispatcher: CoroutineDispatcher = DispatcherProvider.main
    ) : this(context, profilePrefs, ioDispatcher, mainDispatcher, WeatherApiClient(),
        createCityResolver(context.applicationContext))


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
    private val cacheStore = WeatherCacheStore(
        appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    )
    private var scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()

    /**
     * Reducer state is immutable and replaced atomically. Transition methods are serialized so
     * CAN samples cannot race an API/profile transition while the StateFlow remains main-owned.
     */
    @Volatile private var weatherReducerState = WeatherStateReducer.State()
    private val weatherReducerLock = Any()
    private val usarFahrenheit: Boolean
        get() = weatherReducerState.fahrenheit
    @Volatile private var ultimaConsultaOkMs = 0L
    @Volatile private var ultimoIntentoMs = 0L

    private val requestCoordinator = WeatherRequestCoordinator()
    private val inicializacion = CompletableDeferred<Unit>()

    @Volatile private var lastGpsCoordinates: WeatherLocationPolicy.Coordinates? = null
    @Volatile private var lastFetchCoordinates: WeatherLocationPolicy.Coordinates? = null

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
        private fun createCityResolver(context: Context): WeatherCityResolver {
            val geocoder = AndroidWeatherGeocoder(context)
            return WeatherCityResolver { latitude, longitude -> geocoder.resolve(latitude, longitude) }
        }

        data class WeatherSnapshot(
            val available: Boolean,
            val tempText: String = "--",
            val emoji: String = "☁️",
            val updatedAtMs: Long = 0L,
            val stale: Boolean = false
        )

        private const val THROTTLE_MS      = 900_000L
        private const val STALE_AFTER_MS   = 3_600_000L

        // Delegado a WeatherFormat (pura/testeable); se mantiene aquí por compatibilidad de API.
        fun emojiDeWeathercode(code: Int): String = WeatherFormat.emojiDeWeathercode(code)

        fun cachedSnapshot(context: Context): WeatherSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            val record = WeatherCacheStore(prefs).load()
                ?: return WeatherSnapshot(available = false)
            return WeatherSnapshot(
                available = true,
                tempText = record.diagnosticTempText,
                emoji = record.emoji,
                updatedAtMs = record.lastFetchMs,
                stale = isWeatherTimestampStale(record.lastFetchMs)
            )
        }

        private fun isWeatherTimestampStale(timestampMs: Long): Boolean =
            WeatherPolicy.isStale(System.currentTimeMillis(), timestampMs, STALE_AFTER_MS)
    }

    private data class CachedWeather(val tempCelsius: Int, val state: WeatherState)

    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (liberado.get()) return
        val (previous, next) = synchronized(weatherReducerLock) {
            val previous = weatherReducerState
            val next = WeatherStateReducer.reduce(
                previous,
                WeatherStateReducer.Event.CanbusUpdate(tempCanbus)
            )
            weatherReducerState = next
            previous to next
        }

        // FIX-CANBUS-SPAM: un sample duplicado no publica ni encola trabajo en Main.
        if (next == previous || _state.value == next.visibleState) return

        scope.launch(mainDispatcher) {
            // Main can be delayed while CAN/API/unit/city events advance the reducer.
            // Read and publish atomically so this queued task cannot restore its old snapshot.
            synchronized(weatherReducerLock) {
                publicarEstadoSiCambia(weatherReducerState.visibleState)
            }
        }
    }

    fun actualizarPosicionGps(location: Location) {
        val coordinates = WeatherLocationPolicy.Coordinates(location.latitude, location.longitude)
        lastGpsCoordinates = coordinates
        val prevFetch = lastFetchCoordinates ?: return

        // Si nos hemos movido > 10km
        if (WeatherLocationPolicy.hasMovedBeyond(coordinates, prevFetch, 10_000f)) {
            val ahora = System.currentTimeMillis()
            // Throttle de 5 minutos (300,000 ms) para GPS, con protección ante rollback.
            if (WeatherPolicy.puedePedir(ahora, ultimaConsultaOkMs, ultimoIntentoMs, 300_000L, ignorarThrottle = false)) {
                pedir(coordinates.latitude, coordinates.longitude, ignorarThrottle = true)
            }
        }
    }

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        lanzarPeticion(ignorarThrottle) {
            WeatherLocationPolicy.Coordinates(lat, lon)
        }
    }

    private fun marcarEstadoActualComoCacheSiViejo() {
        val current = _state.value

        // Si arrancamos sin conexión (estado vacío), intentamos rescatar de disco.
        // Leemos directamente KEY_CACHE_TEMP_C (valor Celsius raw guardado por guardarEnCache())
        // en lugar de parsear el texto formateado: evita ambigüedad Fahrenheit/Celsius y es O(1).
        if (current == WeatherState()) {
            cacheStore.load()?.let { record ->
                val rescued = WeatherStateFactory.fromCache(record, usarFahrenheit, stale = true)
                val next = reducirEstado(WeatherStateReducer.Event.OfflineCacheRestored(rescued))
                scope.launch(mainDispatcher) {
                    publicarEstadoSiCambia(next.visibleState)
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
        lanzarPeticion(ignorarThrottle) {
            val gps = lastGpsCoordinates
            if (gps != null) {
                return@lanzarPeticion gps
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
            WeatherLocationPolicy.Coordinates(lat, lon)
        }
    }

    private fun lanzarPeticion(
        ignorarThrottle: Boolean,
        coordinates: suspend () -> WeatherLocationPolicy.Coordinates
    ) {
        if (liberado.get()) return
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + ioDispatcher)

        scope.launch {
            inicializacion.await()
            refrescarPreferenciasInterno()
            if (!isActive) return@launch
            val lease = requestCoordinator.tryStart(
                nowMs = System.currentTimeMillis(),
                lastOkMs = ultimaConsultaOkMs,
                lastAttemptMs = ultimoIntentoMs,
                throttleMs = THROTTLE_MS,
                ignoreThrottle = ignorarThrottle
            ) ?: return@launch
            try {
                registrarIntento()
                val target = coordinates()
                realizarConsultaApi(target.latitude, target.longitude)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
                marcarEstadoActualComoCacheSiViejo()
            } finally {
                lease.close()
            }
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

        withContext(mainDispatcher) {
            val next = reducirEstado(WeatherStateReducer.Event.UnitChanged(nuevaUnidadFahrenheit))
            publicarEstadoSiCambia(next.visibleState)
        }
    }

    private suspend fun realizarConsultaApi(lat: Double, lon: Double) {
        // La lectura se obtiene antes de geocodificar; un fallo de red evita esa consulta.
        val rawData = apiClient.fetch(lat, lon).getOrThrow()
        if (!scope.isActive) return
        lastFetchCoordinates = WeatherLocationPolicy.Coordinates(lat, lon)

        val newState = WeatherStateFactory.fromApi(
            tempCelsius = rawData.tempCelsius,
            emoji = emojiDeWeathercode(rawData.weatherCode),
            weathercode = rawData.weatherCode,
            cityName = cityResolver.cachedCity(lat, lon) ?: "--",
            fahrenheit = usarFahrenheit,
            nowMs = System.currentTimeMillis()
        )

        val generation = withContext(mainDispatcher) {
            aplicarNuevoEstadoApi(rawData.tempCelsius, newState)
        }
        currentCoroutineContext().ensureActive()
        guardarEnCache(rawData.tempCelsius, newState)

        // Keep the request lease while resolving: no overlapping API/cache writers.
        // The reading is already visible and survives a failed or canceled geocoder.
        val city = cityResolver.resolve(lat, lon)
        currentCoroutineContext().ensureActive()
        if (city == "--" || city == newState.cityName) return
        val accepted = withContext(mainDispatcher) {
            val previous = weatherReducerState
            val next = reducirEstado(WeatherStateReducer.Event.CityResolved(generation, city))
            publicarEstadoSiCambia(next.visibleState)
            next != previous && next.apiGeneration == generation
        }
        currentCoroutineContext().ensureActive()
        if (accepted) cacheStore.saveCity(city)
    }

    private fun aplicarNuevoEstadoApi(tempCelsius: Int, newState: WeatherState): Long {
        val next = reducirEstado(WeatherStateReducer.Event.ApiUpdate(tempCelsius, newState))
        publicarEstadoSiCambia(next.visibleState)
        return next.apiGeneration
    }

    private fun registrarIntento() {
        val now = System.currentTimeMillis()
        ultimoIntentoMs = now
        cacheStore.recordAttempt(now)
    }

    private fun guardarEnCache(tempCelsius: Int, newState: WeatherState) {
        val now = newState.updatedAtMs
        ultimaConsultaOkMs = now
        ultimoIntentoMs = now
        cacheStore.saveSuccess(now, tempCelsius, newState)
    }

    /**
     * El OkHttpClient es singleton de proceso. No se cierra aquí porque su
     * dispatcher y connection pool son compartidos por todas las instancias de
     * WeatherManager.
     */
    fun liberar() {
        liberado.set(true)
        scope.cancel()
        requestCoordinator.reset()
    }

    private suspend fun cargarPreferenciasIniciales() {
        val fahrenheit =
            profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        ultimaConsultaOkMs = cacheStore.lastFetchMs()
        ultimoIntentoMs = cacheStore.lastAttemptMs()
        val cached = cargarUltimoEstado(fahrenheit)

        withContext(mainDispatcher) {
            reducirEstado(WeatherStateReducer.Event.UnitChanged(fahrenheit))
            cached?.let {
                reducirEstado(
                    WeatherStateReducer.Event.InitialCacheRestored(
                        temperatureCelsius = it.tempCelsius,
                        state = it.state
                    )
                )
            }
            publicarEstadoSiCambia(weatherReducerState.visibleState)
        }
    }

    private fun cargarUltimoEstado(fahrenheit: Boolean): CachedWeather? {
        val record = cacheStore.load() ?: return null
        val state = WeatherStateFactory.fromCache(
            record = record,
            fahrenheit = fahrenheit,
            stale = isTimestampStale(record.lastFetchMs)
        )
        return CachedWeather(record.tempCelsius, state)
    }

    private fun reducirEstado(event: WeatherStateReducer.Event): WeatherStateReducer.State =
        synchronized(weatherReducerLock) {
            val next = WeatherStateReducer.reduce(weatherReducerState, event)
            weatherReducerState = next
            next
        }

    private fun isTimestampStale(timestampMs: Long): Boolean =
        isWeatherTimestampStale(timestampMs)

    private fun publicarEstadoSiCambia(newState: WeatherState?) {
        if (newState == null || _state.value == newState) return
        _state.value = newState
    }
}
