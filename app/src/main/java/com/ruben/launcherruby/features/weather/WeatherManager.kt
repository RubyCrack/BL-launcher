package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.time.ClockSanity
import android.content.Context
import android.location.Location
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

/** Coordinates weather sources, serialized requests and publication; owns no Activity. */
class WeatherManager internal constructor(
    context: Context,
    private val profilePrefs: ProfilePrefsManager,
    ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher,
    private val apiClient: WeatherApiClient,
    cityResolver: WeatherCityResolver?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val elapsedNowMs: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val networkAvailable: () -> Boolean =
        (context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager).let { connectivity ->
            { runCatching { connectivity?.activeNetwork?.let(connectivity::getNetworkCapabilities)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }.getOrDefault(false) }
        },
    private val retryJitterMs: () -> Long = { kotlin.random.Random.nextLong(60_001L) }
) {
    constructor(
        context: Context,
        profilePrefs: ProfilePrefsManager,
        ioDispatcher: CoroutineDispatcher = DispatcherProvider.network,
        mainDispatcher: CoroutineDispatcher = DispatcherProvider.mainImmediate
    ) : this(context, profilePrefs, ioDispatcher, mainDispatcher, WeatherApiClient(), null)


    // El estado se publica EXCLUSIVAMENTE por [state] (StateFlow). El antiguo WeatherListener era
    // un segundo canal que ningún consumidor llegó a cablear (todos colectan el flow) → eliminado.

    data class WeatherState(
        val temperatura: Int     = 0,
        val emoji: String        = "☁️",
        val textoCorto: String   = "--",
        val weathercode: Int     = -1,
        val unidad: String       = "°C",
        val fuenteCanbus: Boolean = false,
        val updatedAtMs: Long     = 0L,
        val stale: Boolean        = false,
        val fromCache: Boolean    = false,
        val cityName: String      = "--",
        // Null means no reading; a measured zero remains valid.
        // Temperatura canónica en Celsius, independiente de la unidad de display. La UI debe
        // usar ESTO (no `temperatura`) para lógica por umbrales: `temperatura` puede venir en °F
        // y romper comparaciones pensadas en °C (p.ej. el color de fondo del widget).
        val tempCelsius: Int?     = null
    )

    private val appContext: Context        = context.applicationContext
    @Volatile private var lastGpsFix: WeatherLocationPolicy.GpsFix? = null
    private val cityResolver = cityResolver ?: AndroidWeatherGeocoder(appContext) {
        if (gpsEnabled()) lastGpsFix?.recentCoordinates(elapsedNowMs()) else null
    }.let { geocoder -> WeatherCityResolver(geocoder::resolve) }
    private val appPrefs = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val cacheStore = WeatherCacheStore(appPrefs)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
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
    @Volatile private var activeProfileId: String = ProfilePrefsManager.PROFILE_PAPA
    @Volatile private var ultimaConsultaOkMs = 0L
    @Volatile private var ultimoIntentoMs = 0L
    @Volatile private var ultimoIntentoElapsedMs = 0L
    @Volatile private var apiFetchedAtElapsedMs = 0L
    @Volatile private var coldBootActivityAgeMs = 0L
    @Volatile private var coldBootRestoredAtElapsedMs = 0L
    @Volatile private var retryAfterElapsedMs = 0L
    @Volatile private var failureCount = 0
    @Volatile private var lastObservedPowerRevision = JancarMcuEventMonitor.state.value.powerRevision

    private val requestMutex = Mutex()
    private var activeRequest: ActiveRequest? = null
    private var unitRefreshGeneration = 0L
    private val inicializacion = CompletableDeferred<Unit>()

    private val lastGpsCoordinates: WeatherLocationPolicy.Coordinates? get() = lastGpsFix?.coordinates
    @Volatile private var lastFetchCoordinates: WeatherLocationPolicy.Coordinates? = null
    @Volatile private var lastFetchSource: LocationSource? = null
    @Volatile private var lastAttemptCoordinates: WeatherLocationPolicy.Coordinates? = null
    @Volatile private var lastAttemptSource: LocationSource? = null

    private enum class LocationSource { EXPLICIT, CONFIGURED, GPS }

    private data class RequestTarget(
        val coordinates: WeatherLocationPolicy.Coordinates,
        val source: LocationSource = LocationSource.EXPLICIT
    )

    private data class ActiveRequest(val coordinates: WeatherLocationPolicy.Coordinates, val job: Job)

    // A released manager cannot restart work.
    private val liberado = AtomicBoolean(false)

    init {
        scope.launch {
            try {
                cargarPreferenciasIniciales()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("WeatherManager", "Error cargando preferencias iniciales: ${e.message}")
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

        private const val THROTTLE_MS      = 900_000L
        private const val GPS_THROTTLE_MS = 300_000L
        private const val STALE_AFTER_MS   = 3_600_000L

        fun cachedSnapshot(context: Context): WeatherSnapshot {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            val expectedProfile = ProfilePrefsManager(appContext).activeProfile
            val record = WeatherCacheStore(prefs).load(expectedProfile = expectedProfile)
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

    fun actualizarTemperaturaCanbus(tempCanbus: Int?) {
        if (liberado.get()) return
        val changed = synchronized(weatherReducerLock) {
            val previous = weatherReducerState
            if (previous.canbusTemperatureCelsius == tempCanbus) return
            val next = WeatherStateReducer.reduce(
                previous,
                WeatherStateReducer.Event.CanbusUpdate(tempCanbus)
            )
            weatherReducerState = next
            _state.value != next.visibleState
        }
        if (!changed) return

        scope.launch(mainDispatcher) {
            // Main can be delayed while CAN/API/unit/city events advance the reducer.
            // Read and publish atomically so this queued task cannot restore its old snapshot.
            publicarEstadoActual()
        }
    }

    fun actualizarPosicionGps(location: Location) {
        if (liberado.get() || !gpsEnabled()) return
        val coordinates = WeatherLocationPolicy.Coordinates(location.latitude, location.longitude)
        if (!coordinates.isValid()) return
        val fix = WeatherLocationPolicy.GpsFix(coordinates, location.elapsedRealtimeNanos / 1_000_000L)
        synchronized(weatherReducerLock) {
            if (fix.recentCoordinates(elapsedNowMs()) == null ||
                lastGpsFix?.let { fix.sampledAtElapsedMs <= it.sampledAtElapsedMs } == true) return
            lastGpsFix = fix
        }
        val previous = lastFetchCoordinates
        if (previous == null || WeatherLocationPolicy.hasMovedBeyond(coordinates, previous, 10_000f)) {
            val power = JancarMcuEventMonitor.state.value
            if (!power.powerAwake) return
            if (power.powerRevision == lastObservedPowerRevision &&
                elapsedNowMs() < retryAfterElapsedMs &&
                (weatherReducerState.apiState == null || weatherReducerState.visibleState.stale)) return
            lanzarPeticion(ignorarThrottle = false, throttleMs = GPS_THROTTLE_MS) {
                RequestTarget(lastGpsCoordinates ?: coordinates, LocationSource.GPS)
            }
        }
    }

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        val coordinates = WeatherLocationPolicy.Coordinates(lat, lon)
        if (!coordinates.isValid()) return
        lanzarPeticion(ignorarThrottle) { RequestTarget(coordinates) }
    }

    private fun marcarEstadoActualComoCacheSiViejo() {
        val current = weatherReducerState
        val currentApi = current.apiState
        if (currentApi != null && (current.visibleState.stale || !isApiStateStale(currentApi))) return
        if (currentApi == null && current.visibleState.tempCelsius != null) return
        val targetProfile = activeProfileId
        val cached = if (current.visibleState.tempCelsius == null) {
            cacheStore.load(expectedProfile = targetProfile)
        } else {
            null
        }
        if (current.visibleState.tempCelsius == null && cached == null) return
        scope.launch(mainDispatcher) {
            synchronized(weatherReducerLock) {
                if (activeProfileId != targetProfile) return@synchronized
                val latest = weatherReducerState
                val latestApi = latest.apiState
                if (latest.visibleState.tempCelsius == null) {
                    cached?.let {
                        reducirEstado(WeatherStateReducer.Event.OfflineCacheRestored(
                            WeatherStateFactory.fromCache(it, usarFahrenheit, stale = true)
                        ))
                    }
                } else if (latestApi != null && !latest.visibleState.stale && isApiStateStale(latestApi)) {
                    reducirEstado(WeatherStateReducer.Event.MarkStale)
                }
                publicarEstadoActual()
            }
        }
    }

    /** Lee coordenadas y valida el throttle dentro del scope de IO. */
    fun pedirConPrefs(ignorarThrottle: Boolean = false) {
        lanzarPeticion(ignorarThrottle) {
            val gps = lastGpsCoordinates.takeIf { gpsEnabled() }
            if (gps != null) {
                return@lanzarPeticion RequestTarget(gps, LocationSource.GPS)
            }

            // I/O de prefs en ioDispatcher, fuera del UI thread.
            RequestTarget(configuredCoordinates(), LocationSource.CONFIGURED)
        }
    }

    private fun configuredCoordinates(): WeatherLocationPolicy.Coordinates {
        val (lat, lon) = profilePrefs.getCoordinates(activeProfileId)
        return WeatherLocationPolicy.Coordinates(lat, lon)
    }

    private fun gpsEnabled(): Boolean = profilePrefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)

    private fun lanzarPeticion(
        ignorarThrottle: Boolean,
        throttleMs: Long = THROTTLE_MS,
        target: suspend () -> RequestTarget
    ) {
        if (liberado.get()) return

        scope.launch {
            inicializacion.await()
            if (!isActive) return@launch
            try {
                requestMutex.withLock {
                    refrescarPreferenciasInterno()
                    marcarEstadoActualComoCacheSiViejo()
                    val destination = target()
                    val coordinates = destination.coordinates
                    val requiresGps = destination.source == LocationSource.GPS
                    if (!coordinates.isValid() || (requiresGps && !gpsEnabled())) return@withLock
                    val configured = destination.source == LocationSource.CONFIGURED
                    val previous = activeRequest?.takeUnless { it.job.isCompleted }
                    fun locationChanged(previous: WeatherLocationPolicy.Coordinates): Boolean =
                        if (configured) previous != coordinates
                        else WeatherLocationPolicy.hasMovedBeyond(coordinates, previous, 10_000f)
                    val sameRequest = previous != null && !locationChanged(previous.coordinates)
                    if (previous != null && !sameRequest) {
                        previous.job.cancelAndJoin()
                    }
                    if (lastFetchCoordinates?.let(::locationChanged) == true) {
                        withContext(mainDispatcher) {
                            synchronized(weatherReducerLock) {
                                if (weatherReducerState.apiState != null && !weatherReducerState.visibleState.stale) {
                                    reducirEstado(WeatherStateReducer.Event.MarkStale)
                                    publicarEstadoActual()
                                }
                            }
                        }
                    }
                    if (sameRequest) return@withLock
                    val currentPower = JancarMcuEventMonitor.state.value
                    if (!currentPower.powerAwake) return@withLock
                    if (currentPower.powerRevision != lastObservedPowerRevision) {
                        lastObservedPowerRevision = currentPower.powerRevision
                        failureCount = 0
                        retryAfterElapsedMs = 0L
                    }
                    if (!networkAvailable() || elapsedNowMs() < retryAfterElapsedMs) return@withLock
                    val bypassThrottle = ignorarThrottle ||
                        (configured && lastAttemptCoordinates != coordinates) ||
                        (requiresGps && lastAttemptSource == LocationSource.CONFIGURED && lastFetchSource != LocationSource.GPS)
                    val coldBootThrottled = !bypassThrottle && coldBootActivityAgeMs > 0L &&
                        (elapsedNowMs() - coldBootRestoredAtElapsedMs).coerceAtLeast(0L) + coldBootActivityAgeMs < throttleMs
                    if (coldBootThrottled || !WeatherPolicy.puedePedir(
                            elapsedNowMs(), 0L, ultimoIntentoElapsedMs, throttleMs, bypassThrottle
                        )) return@withLock

                    val requestProfile = activeProfileId
                    val requestResetGen = ProfilePrefsManager.resetGeneration()
                    val requestSource = destination.source
                    val job = scope.launch(start = CoroutineStart.LAZY) request@ {
                        val power = JancarMcuEventMonitor.state.value
                        val powerObserver = launch(start = CoroutineStart.UNDISPATCHED) {
                            JancarMcuEventMonitor.state.first { !it.powerAwake || it.powerRevision != power.powerRevision }
                            this@request.cancel()
                        }
                        try {
                            if (!power.powerAwake || !networkAvailable() || (requiresGps && !gpsEnabled())) return@request
                            if (!ProfilePrefsManager.runIfResetGenerationCurrent(requestResetGen) {
                                    if (activeProfileId != requestProfile || profilePrefs.activeProfile != requestProfile ||
                                        JancarMcuEventMonitor.state.value.let { !it.powerAwake || it.powerRevision != power.powerRevision }) {
                                        throw CancellationException("Weather session changed")
                                    }
                                    registrarIntento(coordinates, requestProfile, requestSource)
                                }) return@request
                            realizarConsultaApi(
                                coordinates.latitude,
                                coordinates.longitude,
                                power.powerRevision,
                                requestProfile,
                                requestResetGen,
                                requestSource
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failureCount = (failureCount + 1).coerceAtMost(3)
                            retryAfterElapsedMs = elapsedNowMs() + WeatherPolicy.retryDelayMs(failureCount, retryJitterMs())
                            Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
                            marcarEstadoActualComoCacheSiViejo()
                        } finally {
                            powerObserver.cancel()
                        }
                    }
                    activeRequest = ActiveRequest(coordinates, job)
                    job.start()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
                marcarEstadoActualComoCacheSiViejo()
            }
        }
    }

    fun refrescarPreferencias() {
        if (liberado.get()) return
        scope.launch {
            inicializacion.await()
            if (!isActive) return@launch
            try {
                requestMutex.withLock {
                    refrescarPreferenciasInterno()
                    marcarEstadoActualComoCacheSiViejo()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("WeatherManager", "Error refrescando preferencias: ${e.message}")
            }
        }
    }

    private suspend fun refrescarPreferenciasInterno() {
        val currentProfile = profilePrefs.activeProfile
        val nuevaUnidadFahrenheit =
            profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        val profileChanged = currentProfile != activeProfileId
        if (!profileChanged && nuevaUnidadFahrenheit == usarFahrenheit) return
        val generation = synchronized(weatherReducerLock) { ++unitRefreshGeneration }

        if (profileChanged) {
            activeRequest?.takeUnless { it.job.isCompleted }?.job?.cancelAndJoin()
            activeRequest = null
            val cached = restoreProfileCacheState(currentProfile, nuevaUnidadFahrenheit)
            withContext(mainDispatcher) {
                synchronized(weatherReducerLock) {
                    if (generation != unitRefreshGeneration) return@synchronized
                    activeProfileId = currentProfile
                    reducirEstado(WeatherStateReducer.Event.ProfileChanged(nuevaUnidadFahrenheit, cached))
                    publicarEstadoActual()
                }
            }
            return
        }

        withContext(mainDispatcher) {
            synchronized(weatherReducerLock) {
                if (generation != unitRefreshGeneration) return@synchronized
                reducirEstado(WeatherStateReducer.Event.UnitChanged(nuevaUnidadFahrenheit))
                publicarEstadoActual()
            }
        }
    }

    private suspend fun realizarConsultaApi(
        lat: Double,
        lon: Double,
        powerRevision: Long,
        requestProfile: String,
        requestResetGen: Long,
        requestSource: LocationSource
    ) {
        fun ensureCurrentSession() {
            if (JancarMcuEventMonitor.state.value.let { !it.powerAwake || it.powerRevision != powerRevision })
                throw CancellationException("Weather power session ended")
            if (activeProfileId != requestProfile ||
                profilePrefs.activeProfile != requestProfile ||
                ProfilePrefsManager.resetGeneration() != requestResetGen)
                throw CancellationException("Weather profile changed")
        }
        ensureCurrentSession()
        // La lectura se obtiene antes de geocodificar; un fallo de red evita esa consulta.
        val rawData = apiClient.fetch(lat, lon).getOrThrow()
        currentCoroutineContext().ensureActive()
        ensureCurrentSession()
        val coordinates = WeatherLocationPolicy.Coordinates(lat, lon)

        val newState = WeatherStateFactory.fromApi(
            tempCelsius = rawData.tempCelsius,
            emoji = WeatherFormat.emojiDeWeathercode(rawData.weatherCode),
            weathercode = rawData.weatherCode,
            cityName = cityResolver.cachedCity(lat, lon) ?: "--",
            fahrenheit = usarFahrenheit,
            nowMs = nowMs()
        )

        var generation = 0L
        if (!ProfilePrefsManager.runIfResetGenerationCurrent(requestResetGen) {
                withContext(mainDispatcher) {
                    ensureCurrentSession()
                    val (publishedGeneration, publishedState) = aplicarNuevoEstadoApi(newState)
                    generation = publishedGeneration
                    apiFetchedAtElapsedMs = elapsedNowMs()
                    failureCount = 0
                    retryAfterElapsedMs = 0L
                    lastFetchCoordinates = coordinates
                    lastFetchSource = requestSource
                    guardarEnCache(publishedState, coordinates, requestProfile)
                }
            }) throw CancellationException("Weather reset")

        // The request remains active while resolving: no overlapping API/cache writers.
        // The reading is already visible and survives a failed or canceled geocoder.
        ensureCurrentSession()
        val city = cityResolver.resolve(lat, lon)
        currentCoroutineContext().ensureActive()
        if (city == "--" || city == newState.cityName) return
        if (!ProfilePrefsManager.runIfResetGenerationCurrent(requestResetGen) {
                withContext(mainDispatcher) {
                    synchronized(weatherReducerLock) {
                        ensureCurrentSession()
                        val previous = weatherReducerState
                        val next = reducirEstado(WeatherStateReducer.Event.CityResolved(generation, city))
                        publicarEstadoActual()
                        if (next != previous && next.apiGeneration == generation) {
                            cacheStore.saveCity(city, coordinates, requestProfile)
                        }
                    }
                }
            }) throw CancellationException("Weather reset")
    }

    private fun aplicarNuevoEstadoApi(newState: WeatherState): Pair<Long, WeatherState> =
        synchronized(weatherReducerLock) {
            val next = reducirEstado(WeatherStateReducer.Event.ApiUpdate(newState))
            publicarEstadoActual()
            next.apiGeneration to (next.apiState ?: newState)
        }

    private fun registrarIntento(
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String,
        source: LocationSource
    ) {
        val now = nowMs()
        ultimoIntentoMs = now
        ultimoIntentoElapsedMs = elapsedNowMs()
        coldBootActivityAgeMs = 0L
        coldBootRestoredAtElapsedMs = 0L
        lastAttemptCoordinates = coordinates
        lastAttemptSource = source
        cacheStore.recordAttempt(now, coordinates, profileId)
    }

    private fun guardarEnCache(
        newState: WeatherState,
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String
    ) {
        val now = newState.updatedAtMs
        ultimaConsultaOkMs = now
        ultimoIntentoMs = now
        ultimoIntentoElapsedMs = elapsedNowMs()
        coldBootActivityAgeMs = 0L
        coldBootRestoredAtElapsedMs = 0L
        cacheStore.saveSuccess(newState, coordinates, profileId)
    }

    /**
     * El OkHttpClient es singleton de proceso. No se cierra aquí porque su
     * dispatcher y connection pool son compartidos por todas las instancias de
     * WeatherManager.
     */
    fun liberar() {
        liberado.set(true)
        scope.cancel()
    }

    private suspend fun cargarPreferenciasIniciales() {
        val profile = profilePrefs.activeProfile
        val fahrenheit =
            profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        val cached = restoreProfileCacheState(profile, fahrenheit)

        withContext(mainDispatcher) {
            reducirEstado(WeatherStateReducer.Event.UnitChanged(fahrenheit))
            cached?.let {
                reducirEstado(
                    WeatherStateReducer.Event.InitialCacheRestored(it)
                )
            }
            publicarEstadoActual()
        }
    }

    private fun restoreProfileCacheState(profile: String, fahrenheit: Boolean): WeatherState? {
        activeProfileId = profile
        apiFetchedAtElapsedMs = 0L
        lastAttemptSource = null
        lastFetchSource = null
        val record = cacheStore.load(expectedProfile = profile)
        ultimaConsultaOkMs = record?.lastFetchMs ?: 0L
        ultimoIntentoMs = cacheStore.lastAttemptMs(expectedProfile = profile)
        val wallNow = nowMs()
        val elapsedNow = elapsedNowMs()
        val activityMs = listOf(ultimaConsultaOkMs, ultimoIntentoMs).filter {
            it > 0L && it - wallNow <= ClockSanity.DEFAULT_TOLERANCE_MS
        }.maxOrNull()
        val ageMs = activityMs?.let { (wallNow - it).coerceAtLeast(0L) }
        if (ageMs != null && elapsedNow <= ageMs) {
            ultimoIntentoElapsedMs = 0L
            coldBootActivityAgeMs = ageMs
            coldBootRestoredAtElapsedMs = elapsedNow
        } else {
            ultimoIntentoElapsedMs = ageMs?.let { elapsedNow - it } ?: 0L
            coldBootActivityAgeMs = 0L
            coldBootRestoredAtElapsedMs = 0L
        }
        retryAfterElapsedMs = 0L
        failureCount = 0
        lastFetchCoordinates = record?.coordinates
        // Legacy successful caches have no separate attempt coordinates.
        lastAttemptCoordinates = cacheStore.lastAttemptCoordinates(expectedProfile = profile) ?: record?.coordinates
        record?.coordinates?.let { cityResolver.restore(it.latitude, it.longitude, record.cityName) }
        return record?.let {
            val configuredMismatch = it.coordinates != null && !gpsEnabled() &&
                it.coordinates != configuredCoordinates()
            WeatherStateFactory.fromCache(
                it,
                fahrenheit,
                configuredMismatch || isTimestampStale(it.lastFetchMs)
            )
        }
    }

    private fun reducirEstado(event: WeatherStateReducer.Event): WeatherStateReducer.State =
        synchronized(weatherReducerLock) {
            val next = WeatherStateReducer.reduce(weatherReducerState, event)
            weatherReducerState = next
            next
        }

    private fun isApiStateStale(apiState: WeatherState): Boolean {
        val now = nowMs()
        val clockJumpedAcrossSanity = ClockSanity.isImplausible(now) != ClockSanity.isImplausible(apiState.updatedAtMs)
        return if (apiFetchedAtElapsedMs > 0L && clockJumpedAcrossSanity) {
            elapsedNowMs() - apiFetchedAtElapsedMs > STALE_AFTER_MS
        } else {
            isTimestampStale(apiState.updatedAtMs)
        }
    }

    private fun isTimestampStale(timestampMs: Long): Boolean =
        WeatherPolicy.isStale(nowMs(), timestampMs, STALE_AFTER_MS)

    private fun publicarEstadoActual() = synchronized(weatherReducerLock) {
        val current = weatherReducerState.visibleState
        if (_state.value != current) _state.value = current
    }
}
