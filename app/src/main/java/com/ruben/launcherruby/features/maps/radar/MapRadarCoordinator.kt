package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.data.RadarRepository
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.lang.ref.WeakReference
import java.util.Locale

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
    private val repository: RadarRepository = RadarRepository(),
    private val overlay: RadarOverlayManager = RadarOverlayManager(),
    private val canonicalizer: RadarCanonicalizer = RadarCanonicalizer(),
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) {
    companion object {
        private const val DIAGNOSTIC_MIN_INTERVAL_MS = 30_000L
    }

    private val deliveryGate = MapRadarDeliveryGate()
    private var enabled = false
    private var released = false
    private var lastSkippedLogMs = 0L
    private var lastSkippedSignature = ""

    fun initialize() {
        if (!released) overlay.inicializar()
    }

    fun setEnabled(value: Boolean) {
        if (released || enabled == value) return
        enabled = value
        if (value) {
            deliveryGate.enable()
        } else {
            deliveryGate.disable()
            repository.cancelar()
            overlay.limpiar(resetAnchor = true)
        }
    }

    fun setDecorativeAnimations(enabled: Boolean) {
        if (!released) overlay.setAnimacionesDecorativas(enabled)
    }

    fun queryIfNeeded(
        map: GoogleMap?,
        location: Location,
        latitude: Double,
        longitude: Double
    ) {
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

        val requestGeneration = deliveryGate.newRequest() ?: return
        val mapReference = WeakReference(requireNotNull(map))
        logStart(location, requireNotNull(zoom))
        repository.consultar(
            lat = latitude,
            lng = longitude,
            onResultado = { radars ->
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
                mainHandler.post {
                    if (!deliveryGate.accepts(requestGeneration)) return@post
                    val currentMap = mapReference.get() ?: return@post
                    logCanonicalized(radars.size, canonical.size)
                    logResult(canonical, location)
                    overlay.actualizar(currentMap, canonical, location)
                }
            },
            onError = { reason ->
                mainHandler.post {
                    if (deliveryGate.accepts(requestGeneration)) logError(reason, location)
                }
            }
        )
    }

    fun animateNearby(map: GoogleMap, location: Location) {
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
        repository.cancelar()
        mainHandler.removeCallbacksAndMessages(null)
        overlay.liberar()
    }

    private fun logResult(radars: List<RadarRecord>, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val firstTitle = radars.firstOrNull()?.title?.let(::sanitize) ?: "--"
        CanBusDiagnosticLogger.log(
            networkRadarDiagnostic(
                "RADAR_QUERY_RESULT detected=${radars.isNotEmpty()} count=${radars.size} " +
                    "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)} " +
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
                    "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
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
                    "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
            )
        )
    }

    private fun logError(reason: String, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            networkRadarDiagnostic(
                "RADAR_QUERY_ERROR reason=${sanitize(reason)} " +
                    "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
            )
        )
    }

    private fun formatFloat(value: Float): String = String.format(Locale.US, "%.1f", value)
    private fun formatDouble(value: Double): String = String.format(Locale.US, "%.6f", value)
    private fun sanitize(value: String): String =
        value.replace('\n', ' ').replace('\r', ' ').replace(' ', '_').take(80)
}
