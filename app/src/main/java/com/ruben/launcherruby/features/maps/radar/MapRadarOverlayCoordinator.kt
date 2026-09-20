package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import java.lang.ref.WeakReference

/**
 * Legacy pure policy retained while its pre-runtime contract test still ships.
 * Runtime ownership lives in [RadarRuntimeController]; the overlay coordinator
 * does not consume this decision.
 */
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

/**
 * Optional map consumer for the headless radar runtime.
 *
 * The runtime owns fetching, caching, canonicalization and relevance. This
 * coordinator only keeps the latest immutable record snapshot and renders it
 * whenever a map surface is available.
 */
internal class MapRadarOverlayCoordinator(
    private val overlayManager: RadarOverlayManager,
) {
    private var attachedMap: WeakReference<GoogleMap>? = null
    private var latestRecords: List<RadarRecord> = emptyList()
    private var released = false

    fun attachMap(map: GoogleMap) {
        if (released || attachedMap?.get() === map) return
        if (attachedMap?.get() != null) overlayManager.limpiar()
        attachedMap = WeakReference(map)
        overlayManager.inicializar()
        overlayManager.actualizar(map, latestRecords)
    }

    fun detachMap() {
        if (released) return
        attachedMap = null
        overlayManager.limpiar()
    }

    fun updateRecords(records: List<RadarRecord>) {
        if (released) return
        latestRecords = records.toList()
        attachedMap?.get()?.let { map ->
            overlayManager.actualizar(map, latestRecords)
        }
    }

    fun animateNearby(location: Location) {
        if (released) return
        attachedMap?.get()?.let { map ->
            overlayManager.animarRadarCercano(map, location)
        }
    }

    fun setDecorativeAnimations(enabled: Boolean) {
        if (!released) overlayManager.setAnimacionesDecorativas(enabled)
    }

    fun release() {
        if (released) return
        released = true
        attachedMap = null
        overlayManager.liberar()
    }
}
