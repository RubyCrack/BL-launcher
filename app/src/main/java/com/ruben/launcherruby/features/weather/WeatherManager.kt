package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.time.ClockSanity
import android.content.Context
import android.content.SharedPreferences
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
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher,
    private val apiClient: Lazy<WeatherApiClient>,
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
    ) : this(context, profilePrefs, ioDispatcher, mainDispatcher, lazy { WeatherApiClient() }, null)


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
    private val gpsRevision = MutableStateFlow(0L)
    private val cityResolver = cityResolver ?: AndroidWeatherGeocoder(appContext, gpsRevision) {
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
    @Volatile private var lastActivityElapsedMs: Long? = null
    @Volatile private var apiFetchedAtElapsedMs: Long? = null
    @Volatile private var retryAfterElapsedMs = 0L
    @Volatile private var failureCount = 0
    @Volatile private var lastObservedPowerRevision = JancarMcuEventMonitor.state.value.powerRevision
    @Volatile private var unfinishedAttemptPowerRevision: Long? = null

    private val requestMutex = Mutex()
    private var activeRequest: ActiveRequest? = null
    private var queuedGpsPowerRevision: Long? = null
    private var gpsReplacementRevision: Long? = null
    @Volatile private var canceledGpsAttempt = false
    private var unitRefreshGeneration = 0L
    private val inicializacion = CompletableDeferred<Unit>()

    @Volatile private var lastFetchCoordinates: WeatherLocationPolicy.Coordinates? = null
    @Volatile private var lastFetchSource: LocationSource? = null
    @Volatile private var lastAttemptCoordinates: WeatherLocationPolicy.Coordinates? = null
    @Volatile private var lastAttemptSource: LocationSource? = null

    private enum class LocationSource { EXPLICIT, CONFIGURED, GPS }

    private data class RequestTarget(
        val coordinates: WeatherLocationPolicy.Coordinates,
        val source: LocationSource = LocationSource.EXPLICIT,
        val gpsRevision: Long? = null
    )

    private data class ActiveRequest(
        val target: RequestTarget,
        val apiGenerationAtStart: Long,
        val powerRevision: Long,
        val job: Job
    )

    // A released manager cannot restart work.
    private val liberado = AtomicBoolean(false)

    private val gpsSettingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.Key.GPS_ACTIVADO && !gpsEnabled()) {
            var fallbackRevision: Long? = null
            val gpsRequest = synchronized(weatherReducerLock) {
                val previousRevision = gpsRevision.value
                gpsRevision.value++
                lastGpsFix = null
                val pending = activeRequest?.takeIf {
                    it.target.source == LocationSource.GPS &&
                        it.target.gpsRevision == previousRevision &&
                        !it.job.isCompleted && !it.job.isCancelled &&
                        it.apiGenerationAtStart == weatherReducerState.apiGeneration
                }
                if (pending != null || gpsReplacementRevision == previousRevision) {
                    gpsReplacementRevision = null
                    canceledGpsAttempt = true
                    fallbackRevision = gpsRevision.value
                }
                pending
            }
            gpsRequest?.job?.cancel()
            fallbackRevision?.let { revision ->
                lanzarPeticion(ignorarThrottle = false) {
                    RequestTarget(configuredCoordinates(), LocationSource.CONFIGURED, revision)
                }
            }
        }
    }

    init {
        appPrefs.registerOnSharedPreferenceChangeListener(gpsSettingsListener)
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
        private const val MOVEMENT_THRESHOLD_METERS = 10_000f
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
        val sanitizedTemp = tempCanbus?.takeIf { isSupportedWeatherCelsius(it.toDouble()) }
        val changed = synchronized(weatherReducerLock) {
            val previous = weatherReducerState
            if (previous.canbusTemperatureCelsius == sanitizedTemp) return
            val next = WeatherStateReducer.reduce(
                previous,
                WeatherStateReducer.Event.CanbusUpdate(sanitizedTemp)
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
        val shouldRefresh = synchronized(weatherReducerLock) {
            val now = elapsedNowMs()
            if (!gpsEnabled() || fix.recentCoordinates(now) == null ||
                lastGpsFix?.let { fix.sampledAtElapsedMs <= it.sampledAtElapsedMs } == true) return
            lastGpsFix = fix
            val previous = lastFetchCoordinates
            val active = activeRequest
            val pending = active?.takeUnless { it.job.isCompleted }?.target?.coordinates
            val mismatch = previous != null && gpsAreasDiffer(coordinates, previous)
            // Keep the new fix, but don't enqueue work at 1 Hz once the move is already visible.
            if (mismatch && weatherReducerState.locationMismatch && pending == null &&
                lastFetchSource == LocationSource.GPS && apiFetchedAtElapsedMs?.let { now - it < GPS_THROTTLE_MS } == true &&
                gpsReplacementRevision == null && !canceledGpsAttempt && unfinishedAttemptPowerRevision == null &&
                activeProfileId == profilePrefs.activeProfile) return
            previous == null || mismatch || weatherReducerState.locationMismatch ||
                gpsReplacementRevision == gpsRevision.value ||
                pending?.let { gpsAreasDiffer(coordinates, it) } == true
        }
        if (shouldRefresh) lanzarPeticion(ignorarThrottle = false, gpsUpdate = true, target = ::gpsTarget)
    }

    fun pedir(lat: Double, lon: Double, ignorarThrottle: Boolean = false) {
        val coordinates = WeatherLocationPolicy.Coordinates(lat, lon)
        if (!coordinates.isValid()) return
        lanzarPeticion(ignorarThrottle) { RequestTarget(coordinates) }
    }

    private fun marcarEstadoActualComoCacheSiViejo() {
        val current = weatherReducerState
        val currentApi = current.apiState
        if (currentApi != null && (currentApi.stale || !isApiStateStale(currentApi))) return
        val targetProfile = activeProfileId
        val cached = if (currentApi == null) {
            cacheStore.load(expectedProfile = targetProfile)
        } else {
            null
        }
        if (currentApi == null && cached == null) return
        scope.launch(mainDispatcher) {
            synchronized(weatherReducerLock) {
                if (activeProfileId != targetProfile) return@synchronized
                val latest = weatherReducerState
                val latestApi = latest.apiState
                if (latestApi == null) {
                    cached?.let {
                        reducirEstado(WeatherStateReducer.Event.OfflineCacheRestored(
                            WeatherStateFactory.fromCache(it, usarFahrenheit, stale = true)
                        ))
                    }
                } else if (!latestApi.stale && isApiStateStale(latestApi)) {
                    reducirEstado(WeatherStateReducer.Event.MarkStale)
                }
                publicarEstadoActual()
            }
        }
    }

    /** Lee coordenadas y valida el throttle dentro del scope de IO. */
    fun pedirConPrefs(ignorarThrottle: Boolean = false) {
        lanzarPeticion(ignorarThrottle) {
            // I/O de prefs en ioDispatcher, fuera del UI thread.
            gpsTarget() ?: RequestTarget(configuredCoordinates(), LocationSource.CONFIGURED)
        }
    }

    private fun gpsTarget(): RequestTarget? = synchronized(weatherReducerLock) {
        if (!gpsEnabled()) return@synchronized null
        lastGpsFix?.let { RequestTarget(it.coordinates, LocationSource.GPS, gpsRevision.value) }
    }

    private fun gpsAreasDiffer(a: WeatherLocationPolicy.Coordinates, b: WeatherLocationPolicy.Coordinates): Boolean =
        WeatherLocationPolicy.hasMovedBeyond(a, b, MOVEMENT_THRESHOLD_METERS)

    private fun isCurrentTarget(target: RequestTarget): Boolean = when (target.source) {
        LocationSource.GPS -> target.gpsRevision == gpsRevision.value && gpsEnabled() &&
            lastGpsFix?.coordinates?.let { !gpsAreasDiffer(it, target.coordinates) } == true
        LocationSource.CONFIGURED -> target.coordinates == configuredCoordinates() &&
            (target.gpsRevision == null || (target.gpsRevision == gpsRevision.value && !gpsEnabled()))
        LocationSource.EXPLICIT -> true
    }

    private fun configuredCoordinates(): WeatherLocationPolicy.Coordinates {
        val (lat, lon) = profilePrefs.getCoordinates(activeProfileId)
        return WeatherLocationPolicy.Coordinates(lat, lon)
    }

    private fun gpsEnabled(): Boolean = profilePrefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)

    private fun lanzarPeticion(
        ignorarThrottle: Boolean,
        gpsUpdate: Boolean = false,
        target: () -> RequestTarget?
    ) {
        if (liberado.get()) return
        val powerRevision = JancarMcuEventMonitor.state.value.takeIf { it.powerAwake }?.powerRevision ?: return
        val throttleMs = if (gpsUpdate) GPS_THROTTLE_MS else THROTTLE_MS
        // A queued GPS refresh reads the latest fix when it acquires the mutex.
        if (gpsUpdate) synchronized(weatherReducerLock) {
            if (queuedGpsPowerRevision == powerRevision) return
            queuedGpsPowerRevision = powerRevision
        }

        scope.launch {
            inicializacion.await()
            if (!isActive) return@launch
            try {
                requestMutex.withLock {
                    if (gpsUpdate) synchronized(weatherReducerLock) {
                        if (queuedGpsPowerRevision == powerRevision) queuedGpsPowerRevision = null
                    }
                    if (JancarMcuEventMonitor.state.value.powerRevision != powerRevision) return@withLock
                    refrescarPreferenciasInterno()
                    marcarEstadoActualComoCacheSiViejo()
                    val destination = target() ?: return@withLock
                    val coordinates = destination.coordinates
                    val requiresGps = destination.source == LocationSource.GPS
                    if (!coordinates.isValid() || !synchronized(weatherReducerLock) { isCurrentTarget(destination) }) {
                        return@withLock
                    }
                    val configured = destination.source == LocationSource.CONFIGURED
                    val previous = synchronized(weatherReducerLock) {
                        activeRequest?.takeUnless { it.job.isCompleted }
                    }
                    fun locationChanged(previous: WeatherLocationPolicy.Coordinates): Boolean =
                        if (configured) previous != coordinates else gpsAreasDiffer(coordinates, previous)
                    val sameRequest = previous != null && previous.job.isActive &&
                        previous.powerRevision == powerRevision &&
                        synchronized(weatherReducerLock) { isCurrentTarget(previous.target) } &&
                        !locationChanged(previous.target.coordinates)
                    if (previous != null && !sameRequest) {
                        previous.job.cancelAndJoin()
                        var fallbackRevision: Long? = null
                        synchronized(weatherReducerLock) {
                            if (requiresGps && previous.apiGenerationAtStart == weatherReducerState.apiGeneration) {
                                if (destination.gpsRevision == gpsRevision.value && gpsEnabled()) {
                                    // Keep the bypass until the replacement records an HTTP attempt.
                                    gpsReplacementRevision = destination.gpsRevision
                                } else if (!gpsEnabled()) {
                                    gpsReplacementRevision = null
                                    canceledGpsAttempt = true
                                    fallbackRevision = gpsRevision.value
                                }
                            }
                        }
                        if (fallbackRevision != null) {
                            lanzarPeticion(ignorarThrottle = false) {
                                RequestTarget(configuredCoordinates(), LocationSource.CONFIGURED, fallbackRevision)
                            }
                            return@withLock
                        }
                    }
                    val currentPower = JancarMcuEventMonitor.state.value
                    if (!currentPower.powerAwake || currentPower.powerRevision != powerRevision) return@withLock
                    val mayFetch = !sameRequest
                    if (mayFetch && currentPower.powerRevision != lastObservedPowerRevision) {
                        lastObservedPowerRevision = currentPower.powerRevision
                        failureCount = 0
                        retryAfterElapsedMs = 0L
                    }
                    val matchesGpsReplacement = requiresGps && synchronized(weatherReducerLock) {
                        gpsReplacementRevision == destination.gpsRevision
                    }
                    val bypassThrottle = ignorarThrottle ||
                        unfinishedAttemptPowerRevision?.let { it != powerRevision } == true ||
                        ((configured || requiresGps) && canceledGpsAttempt) ||
                        matchesGpsReplacement ||
                        (configured && lastAttemptCoordinates != coordinates) ||
                        (requiresGps && lastAttemptSource == LocationSource.CONFIGURED && lastFetchSource != LocationSource.GPS)
                    val nowElapsed = elapsedNowMs()
                    val throttled = !bypassThrottle && lastActivityElapsedMs?.let { nowElapsed - it < throttleMs } == true
                    val online = mayFetch && nowElapsed >= retryAfterElapsedMs && !throttled &&
                        networkAvailable()
                    if (JancarMcuEventMonitor.state.value.powerRevision != powerRevision) return@withLock
                    fun locationMismatch(): Boolean = lastFetchCoordinates?.let(::locationChanged) == true
                    if (weatherReducerState.locationMismatch != locationMismatch()) {
                        withContext(mainDispatcher) {
                            synchronized(weatherReducerLock) {
                                if (isCurrentTarget(destination)) {
                                    reducirEstado(WeatherStateReducer.Event.LocationMismatchChanged(locationMismatch()))
                                    publicarEstadoActual()
                                }
                            }
                        }
                    }
                    if (!online) return@withLock

                    val requestProfile = activeProfileId
                    val requestResetGen = ProfilePrefsManager.resetGeneration()
                    val job = scope.launch(start = CoroutineStart.LAZY) request@ {
                        val powerObserver = launch(start = CoroutineStart.UNDISPATCHED) {
                            JancarMcuEventMonitor.state.first { !it.powerAwake || it.powerRevision != powerRevision }
                            this@request.cancel()
                        }
                        try {
                            ensureActive()
                            if (!networkAvailable() || (requiresGps && !gpsEnabled())) return@request
                            realizarConsultaApi(
                                destination,
                                powerRevision,
                                requestProfile,
                                requestResetGen
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            unfinishedAttemptPowerRevision = null
                            failureCount = (failureCount + 1).coerceAtMost(3)
                            retryAfterElapsedMs = elapsedNowMs() + WeatherPolicy.retryDelayMs(failureCount, retryJitterMs())
                            Log.e("WeatherManager", "Error red (Túnel/Señal): ${e.message}")
                            marcarEstadoActualComoCacheSiViejo()
                        } finally {
                            powerObserver.cancel()
                            synchronized(weatherReducerLock) {
                                if (activeRequest?.job === this@request.coroutineContext[Job]) {
                                    activeRequest = null
                                }
                            }
                        }
                    }
                    val admitted = synchronized(weatherReducerLock) {
                        if (!isCurrentTarget(destination)) {
                            false
                        } else {
                            activeRequest = ActiveRequest(destination, weatherReducerState.apiGeneration, powerRevision, job)
                            true
                        }
                    }
                    if (admitted) job.start() else job.cancel()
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
            val toCancel = synchronized(weatherReducerLock) {
                activeRequest?.takeUnless { it.job.isCompleted }.also {
                    activeRequest = null
                    gpsReplacementRevision = null
                }
            }
            toCancel?.job?.cancelAndJoin()
            val restored = readProfileCacheState(currentProfile, nuevaUnidadFahrenheit)
            withContext(mainDispatcher) {
                synchronized(weatherReducerLock) {
                    if (generation != unitRefreshGeneration) return@synchronized
                    val cached = applyRestoredProfileLocked(currentProfile, restored)
                    val locationMismatch = restoredLocationMismatch()
                    reducirEstado(WeatherStateReducer.Event.ProfileChanged(nuevaUnidadFahrenheit, cached, locationMismatch))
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
        target: RequestTarget,
        powerRevision: Long,
        requestProfile: String,
        requestResetGen: Long
    ) {
        fun ensureCurrentSession() {
            if (!synchronized(weatherReducerLock) { isCurrentTarget(target) })
                throw CancellationException("Weather target changed")
            if (JancarMcuEventMonitor.state.value.let { !it.powerAwake || it.powerRevision != powerRevision })
                throw CancellationException("Weather power session ended")
            if (activeProfileId != requestProfile ||
                profilePrefs.activeProfile != requestProfile ||
                ProfilePrefsManager.resetGeneration() != requestResetGen)
                throw CancellationException("Weather profile changed")
        }
        val coordinates = target.coordinates
        val (lat, lon) = coordinates
        val requestContext = currentCoroutineContext()
        if (!ProfilePrefsManager.runIfResetGenerationCurrent(requestResetGen) {
                val attemptedAt = synchronized(weatherReducerLock) {
                    requestContext.ensureActive()
                    ensureCurrentSession()
                    if (target.source == LocationSource.GPS) {
                        gpsReplacementRevision = null
                    }
                    unfinishedAttemptPowerRevision = powerRevision
                    registrarIntento(target)
                }
                if (!ClockSanity.isImplausible(attemptedAt)) {
                    cacheStore.recordAttempt(attemptedAt, coordinates, requestProfile)
                }
            }) return

        // La lectura se obtiene antes de geocodificar; un fallo de red evita esa consulta.
        val rawData = apiClient.value.fetch(lat, lon).getOrThrow()
        requestContext.ensureActive()
        ensureCurrentSession()

        val newState = WeatherStateFactory.fromApi(
            tempCelsius = rawData.tempCelsius,
            emoji = WeatherFormat.emojiDeWeathercode(rawData.weatherCode),
            weathercode = rawData.weatherCode,
            cityName = cityResolver.cachedCity(lat, lon) ?: "--",
            fahrenheit = usarFahrenheit,
            nowMs = nowMs().takeUnless(ClockSanity::isImplausible) ?: 0L
        )

        var generation = 0L
        var publishedState: WeatherState? = null
        try {
            withContext(mainDispatcher) {
                synchronized(weatherReducerLock) {
                    ensureCurrentSession()
                    val (publishedGeneration, stateToCache) = aplicarNuevoEstadoApi(newState)
                    generation = publishedGeneration
                    publishedState = stateToCache
                    val fetchedAt = elapsedNowMs()
                    apiFetchedAtElapsedMs = fetchedAt
                    unfinishedAttemptPowerRevision = null
                    lastActivityElapsedMs = fetchedAt
                    failureCount = 0
                    retryAfterElapsedMs = 0L
                    lastFetchCoordinates = coordinates
                    lastFetchSource = target.source
                    gpsReplacementRevision = null
                }
            }
        } finally {
            publishedState?.let { stateToCache ->
                persistIfResetCurrent(requestResetGen) {
                    cacheStore.saveSuccess(stateToCache, coordinates, requestProfile)
                }
            }
        }

        // The request remains active while resolving: no overlapping API/cache writers.
        // The reading is already visible and survives a failed or canceled geocoder.
        ensureCurrentSession()
        val city = cityResolver.resolve(lat, lon) ?: return
        currentCoroutineContext().ensureActive()
        if (city.name == newState.cityName) return
        var shouldSaveCity = false
        try {
            withContext(mainDispatcher) {
                synchronized(weatherReducerLock) {
                    ensureCurrentSession()
                    if (!canUseCity(city)) return@synchronized
                    val previous = weatherReducerState
                    val next = reducirEstado(WeatherStateReducer.Event.CityResolved(generation, city.name))
                    if (next != previous && next.apiGeneration == generation) {
                        cityResolver.restore(lat, lon, city.name)
                        shouldSaveCity = true
                    }
                    publicarEstadoActual()
                }
            }
        } finally {
            if (shouldSaveCity) {
                persistIfResetCurrent(requestResetGen) {
                    val stillAllowed = synchronized(weatherReducerLock) {
                        canUseCity(city) && activeProfileId == requestProfile && weatherReducerState.apiGeneration == generation
                    }
                    if (stillAllowed) cacheStore.saveCity(city.name, coordinates, requestProfile)
                }
            }
        }
    }

    private fun canUseCity(city: WeatherCityResolver.City): Boolean =
        city.gpsRevision == null || (city.gpsRevision == gpsRevision.value && gpsEnabled())

    private suspend fun persistIfResetCurrent(
        expectedResetGen: Long,
        block: () -> Unit
    ) {
        withContext(ioDispatcher + kotlinx.coroutines.NonCancellable) {
            ProfilePrefsManager.runIfResetGenerationCurrent(expectedResetGen) { block() }
        }
    }

    private fun aplicarNuevoEstadoApi(newState: WeatherState): Pair<Long, WeatherState> =
        synchronized(weatherReducerLock) {
            val next = reducirEstado(WeatherStateReducer.Event.ApiUpdate(newState))
            publicarEstadoActual()
            next.apiGeneration to (next.apiState ?: newState)
        }

    private data class RestoredProfileState(
        val record: WeatherCacheRecord?,
        val cached: WeatherState?,
        val fetchedAtElapsedMs: Long?,
        val lastActivityElapsedMs: Long?,
        val lastAttemptCoordinates: WeatherLocationPolicy.Coordinates?
    )

    private fun registrarIntento(target: RequestTarget): Long {
        canceledGpsAttempt = false
        lastActivityElapsedMs = elapsedNowMs()
        lastAttemptCoordinates = target.coordinates
        lastAttemptSource = target.source
        return nowMs()
    }

    /**
     * El OkHttpClient es singleton de proceso. No se cierra aquí porque su
     * dispatcher y connection pool son compartidos por todas las instancias de
     * WeatherManager.
     */
    fun liberar() {
        liberado.set(true)
        appPrefs.unregisterOnSharedPreferenceChangeListener(gpsSettingsListener)
        scope.cancel()
    }

    private suspend fun cargarPreferenciasIniciales() {
        val profile = profilePrefs.activeProfile
        val fahrenheit =
            profilePrefs.getString(Prefs.Key.UNIDAD_TEMP, Prefs.Default.UNIDAD_TEMP) == "F"
        val restored = readProfileCacheState(profile, fahrenheit)

        withContext(mainDispatcher) {
            synchronized(weatherReducerLock) {
                val cached = applyRestoredProfileLocked(profile, restored)
                val locationMismatch = restoredLocationMismatch()
                reducirEstado(WeatherStateReducer.Event.UnitChanged(fahrenheit))
                cached?.let {
                    reducirEstado(
                        WeatherStateReducer.Event.InitialCacheRestored(it, locationMismatch)
                    )
                }
                publicarEstadoActual()
            }
        }
    }

    private fun readProfileCacheState(profile: String, fahrenheit: Boolean): RestoredProfileState {
        val cache = cacheStore.snapshot(expectedProfile = profile)
        val record = cache.reading
        val now = nowMs()
        val elapsed = elapsedNowMs()
        val age = ClockSanity.plausibleAgeMs(record?.lastFetchMs, now, ClockSanity.DEFAULT_TOLERANCE_MS)
        return RestoredProfileState(
            record = record,
            cached = record?.let { WeatherStateFactory.fromCache(it, fahrenheit, age == null || age > STALE_AFTER_MS) },
            fetchedAtElapsedMs = age?.let { elapsed - it },
            lastActivityElapsedMs = WeatherPolicy.restoreActivityElapsedMs(
                now, elapsed, record?.lastFetchMs ?: 0L, cache.lastAttemptMs
            ),
            // Legacy successful caches have no separate attempt coordinates.
            lastAttemptCoordinates = cache.lastAttemptCoordinates ?: record?.coordinates
        )
    }

    private fun applyRestoredProfileLocked(profile: String, restored: RestoredProfileState): WeatherState? {
        activeProfileId = profile
        canceledGpsAttempt = false
        apiFetchedAtElapsedMs = restored.fetchedAtElapsedMs
        unfinishedAttemptPowerRevision = null
        lastAttemptSource = null
        lastFetchSource = null
        lastActivityElapsedMs = restored.lastActivityElapsedMs
        retryAfterElapsedMs = 0L
        failureCount = 0
        lastFetchCoordinates = restored.record?.coordinates
        lastAttemptCoordinates = restored.lastAttemptCoordinates
        restored.record?.coordinates?.let { cityResolver.restore(it.latitude, it.longitude, restored.record.cityName) }
        return restored.cached
    }

    private fun restoredLocationMismatch(): Boolean =
        lastFetchCoordinates?.let { !gpsEnabled() && it != configuredCoordinates() } == true

    // Callers must hold weatherReducerLock.
    private fun reducirEstado(event: WeatherStateReducer.Event): WeatherStateReducer.State {
        val next = WeatherStateReducer.reduce(weatherReducerState, event)
        weatherReducerState = next
        return next
    }

    private fun isApiStateStale(apiState: WeatherState): Boolean =
        apiFetchedAtElapsedMs?.let { elapsedNowMs() - it > STALE_AFTER_MS }
            ?: isTimestampStale(apiState.updatedAtMs)

    private fun isTimestampStale(timestampMs: Long): Boolean =
        WeatherPolicy.isStale(nowMs(), timestampMs, STALE_AFTER_MS)

    private fun publicarEstadoActual() = synchronized(weatherReducerLock) {
        val current = weatherReducerState.visibleState
        if (_state.value != current) _state.value = current
    }
}
