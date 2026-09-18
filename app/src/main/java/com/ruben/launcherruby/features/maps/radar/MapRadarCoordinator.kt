package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.data.RadarRepository
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.lang.ref.WeakReference
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal enum class RadarQueryDecision {
    Disabled,
    MapUnavailable,
    RefreshNotNeeded,
    RepositoryBusy,
    Query
}

internal fun decideRadarQuery(
    enabled: Boolean,
    mapAvailable: Boolean,
    refreshNeeded: Boolean,
    repositoryReady: Boolean
): RadarQueryDecision = when {
    !enabled -> RadarQueryDecision.Disabled
    !mapAvailable -> RadarQueryDecision.MapUnavailable
    !refreshNeeded -> RadarQueryDecision.RefreshNotNeeded
    !repositoryReady -> RadarQueryDecision.RepositoryBusy
    else -> RadarQueryDecision.Query
}

internal fun networkRadarDiagnostic(message: String): String =
    "$message source=network"

internal class MapRadarCoordinator(
    private val cacheStore: RadarCacheStore,
    private val repository: RadarRepository = RadarRepository(),
    private val overlay: RadarOverlayManager = RadarOverlayManager(),
    private val canonicalizer: RadarCanonicalizer = RadarCanonicalizer(),
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val wallClockMs: () -> Long = System::currentTimeMillis
) {
    companion object {
        private const val DIAGNOSTIC_MIN_INTERVAL_MS = 30_000L
    }

    private val deliveryGate = MapRadarDeliveryGate()
    private val cacheProbePolicy = RadarCacheProbePolicy()
    private val ioScope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)
    private var enabled = false
    private var released = false
    private var attachedMap: WeakReference<GoogleMap>? = null
    private var cacheLookupJob: Job? = null
    private var cacheLookupSequence = 0L
    private var lastSkippedLogMs = 0L
    private var lastSkippedSignature = ""

    fun initialize() {
        if (!released) overlay.inicializar()
    }

    fun attachMap(map: GoogleMap) {
        if (released || attachedMap?.get() === map) return
        if (attachedMap?.get() != null) overlay.limpiar(resetAnchor = true)
        attachedMap = WeakReference(map)
        deliveryGate.replaceMap()
        resetCacheLookup()
    }

    fun detachMap(map: GoogleMap) {
        if (attachedMap?.get() !== map) return
        attachedMap = null
        deliveryGate.replaceMap()
        resetCacheLookup()
        overlay.limpiar(resetAnchor = true)
    }

    fun setEnabled(value: Boolean) {
        if (released || enabled == value) return
        enabled = value
        if (value) {
            deliveryGate.enable()
        } else {
            deliveryGate.disable()
            repository.cancelar()
            resetCacheLookup()
            overlay.limpiar(resetAnchor = true)
        }
    }

    fun setDecorativeAnimations(enabled: Boolean) {
        if (!released) overlay.setAnimacionesDecorativas(enabled)
    }

    fun queryIfNeeded(
        location: Location,
        latitude: Double,
        longitude: Double
    ) {
        val map = attachedMap?.get()
        if (enabled && !released && map != null) {
            loadCacheIfNeeded(map, location, latitude, longitude)
        }

        val zoom = map?.cameraPosition?.zoom
        val refreshNeeded = map != null && zoom != null && overlay.shouldRefresh(location, zoom)
        when (decideRadarQuery(enabled && !released, map != null, refreshNeeded, repositoryReady = true)) {
            RadarQueryDecision.Disabled, RadarQueryDecision.MapUnavailable -> return
            RadarQueryDecision.RefreshNotNeeded -> {
                logSkipped("no_refresh_zoom_or_distance", location, requireNotNull(zoom))
                return
            }
            RadarQueryDecision.RepositoryBusy, RadarQueryDecision.Query -> Unit
        }

        repository.liberarSiColgado()
        val repositoryReady = repository.puedeConsultar()
        if (decideRadarQuery(true, true, true, repositoryReady) == RadarQueryDecision.RepositoryBusy) {
            logSkipped("repo_busy_or_backoff", location, requireNotNull(zoom))
            return
        }

        val deliveryToken = deliveryGate.newNetworkRequest() ?: return
        val mapReference = WeakReference(requireNotNull(map))
        val requestLocation = Location(location)
        logStart(requestLocation, requireNotNull(zoom))
        repository.consultar(
            lat = latitude,
            lng = longitude,
            onResultado = { radars ->
                ioScope.launch {
                    val canonical = canonicalizer.canonicalize(
                        radars.map { radar ->
                            RadarRecord(
                                id = radar.id,
                                latitude = radar.posicion.latitude,
                                longitude = radar.posicion.longitude,
                                title = radar.titulo
                            )
                        }
                    )
                    val fetchedAtWallMs = wallClockMs().takeUnless(ClockSanity::isImplausible)
                    mainHandler.post {
                        val currentMap = mapReference.get() ?: return@post
                        if (attachedMap?.get() !== currentMap) return@post
                        if (!deliveryGate.acceptNetworkSuccess(deliveryToken)) return@post
                        cacheProbePolicy.recordHit(latitude, longitude)
                        logCanonicalized(radars.size, canonical.size)
                        logResult(canonical, requestLocation)
                        overlay.actualizar(currentMap, canonical, requestLocation)
                        ioScope.launch {
                            cacheStore.put(
                                RadarCacheZone(
                                    anchorLatitude = latitude,
                                    anchorLongitude = longitude,
                                    fetchedAtWallMs = fetchedAtWallMs,
                                    records = canonical
                                )
                            )
                        }
                    }
                }
            },
            onError = { reason ->
                mainHandler.post {
                    if (deliveryGate.acceptNetworkFailure(deliveryToken)) {
                        logError(reason, requestLocation)
                    }
                }
            }
        )
    }

    private fun loadCacheIfNeeded(
        map: GoogleMap,
        location: Location,
        latitude: Double,
        longitude: Double
    ) {
        if (cacheLookupJob?.isActive == true) return
        if (!cacheProbePolicy.shouldProbe(latitude, longitude)) return
        val deliveryToken = deliveryGate.newCacheRequest() ?: return

        val lookupSequence = ++cacheLookupSequence
        val mapReference = WeakReference(map)
        val requestLocation = Location(location)
        cacheProbePolicy.recordMiss(latitude, longitude)
        cacheLookupJob = ioScope.launch {
            val rawHit = cacheStore.findNearest(latitude, longitude, wallClockMs())
            val hit = rawHit?.let { cacheHit ->
                val canonical = canonicalizer.canonicalize(cacheHit.zone.records)
                if (canonical != cacheHit.zone.records) {
                    cacheStore.put(cacheHit.zone.copy(records = canonical))
                }
                cacheHit.copy(zone = cacheHit.zone.copy(records = canonical))
            }
            mainHandler.post {
                if (lookupSequence == cacheLookupSequence) cacheLookupJob = null
                val currentMap = mapReference.get() ?: return@post
                if (attachedMap?.get() !== currentMap) return@post
                if (!deliveryGate.acceptCache(deliveryToken)) return@post
                if (hit == null) {
                    logCacheMiss(requestLocation)
                    return@post
                }
                cacheProbePolicy.recordHit(
                    hit.zone.anchorLatitude,
                    hit.zone.anchorLongitude
                )
                logCanonicalized(rawHit.zone.records.size, hit.zone.records.size)
                logCacheHit(hit, requestLocation)
                // Cache display must not become the online refresh anchor.
                overlay.actualizar(currentMap, hit.zone.records, anchorLocation = null)
            }
        }
    }

    private fun resetCacheLookup() {
        cacheLookupSequence++
        cacheLookupJob?.cancel()
        cacheLookupJob = null
        cacheProbePolicy.reset()
    }

    fun animateNearby(location: Location) {
        val map = attachedMap?.get() ?: return
        if (enabled && !released) overlay.animarRadarCercano(map, location)
    }

    fun relevantRadar(
        location: Location,
        bearingDegrees: Float?,
        speedKmh: Float
    ): MapSafetyState.RadarInfo? =
        if (enabled && !released) {
            overlay.radarRelevante(location, bearingDegrees, speedKmh)
        } else {
            null
        }

    fun activeRadarCount(): Int = overlay.activeRadarCount()

    fun release() {
        if (released) return
        released = true
        enabled = false
        deliveryGate.release()
        resetCacheLookup()
        repository.cancelar()
        ioScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        attachedMap = null
        overlay.liberar()
    }

    private fun logCacheHit(hit: RadarCacheHit, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val age = hit.age.ageMs?.toString() ?: "unknown"
        CanBusDiagnosticLogger.log(
            "RADAR_CACHE result=hit distanceM=${formatDouble(hit.distanceMeters)} " +
                "ageMs=$age stale=${hit.age.status == RadarCacheAgeStatus.STALE} " +
                "count=${hit.zone.records.size} " +
                "lat=${formatCoordinate(location.latitude)} lng=${formatCoordinate(location.longitude)}"
        )
    }

    private fun logCacheMiss(location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            "RADAR_CACHE result=miss " +
                "lat=${formatCoordinate(location.latitude)} lng=${formatCoordinate(location.longitude)}"
        )
    }

    private fun logResult(radars: List<RadarRecord>, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val firstTitle = radars.firstOrNull()?.title?.let(::sanitize) ?: "--"
        CanBusDiagnosticLogger.log(
            networkRadarDiagnostic(
                "RADAR_QUERY_RESULT detected=${radars.isNotEmpty()} count=${radars.size} " +
                    "lat=${formatCoordinate(location.latitude)} lng=${formatCoordinate(location.longitude)} " +
                    "firstTitle=$firstTitle"
            )
        )
    }

    private fun logCanonicalized(inputCount: Int, outputCount: Int) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            "RADAR_CANONICALIZED input=$inputCount output=$outputCount"
        )
    }

    private fun logStart(location: Location, zoom: Float) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            networkRadarDiagnostic(
                "RADAR_QUERY_START zoom=${formatFloat(zoom)} activeMarkers=${activeRadarCount()} " +
                    "lat=${formatCoordinate(location.latitude)} lng=${formatCoordinate(location.longitude)}"
            )
        )
    }

    private fun logSkipped(reason: String, location: Location, zoom: Float) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val signature = "skip:$reason:${activeRadarCount()}"
        val now = SystemClock.elapsedRealtime()
        if (signature == lastSkippedSignature && now - lastSkippedLogMs < DIAGNOSTIC_MIN_INTERVAL_MS) return
        lastSkippedSignature = signature
        lastSkippedLogMs = now
        CanBusDiagnosticLogger.log(
            networkRadarDiagnostic(
                "RADAR_QUERY_SKIPPED reason=$reason zoom=${formatFloat(zoom)} " +
                    "activeMarkers=${activeRadarCount()} " +
                    "lat=${formatCoordinate(location.latitude)} lng=${formatCoordinate(location.longitude)}"
            )
        )
    }

    private fun logError(reason: String, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            networkRadarDiagnostic(
                "RADAR_QUERY_ERROR reason=${sanitize(reason)} " +
                    "lat=${formatCoordinate(location.latitude)} lng=${formatCoordinate(location.longitude)}"
            )
        )
    }

    private fun formatFloat(value: Float): String = String.format(Locale.US, "%.1f", value)
    private fun formatDouble(value: Double): String = String.format(Locale.US, "%.6f", value)
    private fun formatCoordinate(value: Double): String = String.format(Locale.US, "%.3f", value)
    private fun sanitize(value: String): String =
        value.replace('\n', ' ').replace('\r', ' ').replace(' ', '_').take(80)
}
