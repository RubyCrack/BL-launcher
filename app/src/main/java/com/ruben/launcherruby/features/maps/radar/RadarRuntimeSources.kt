package com.ruben.launcherruby.features.maps.radar

import com.google.android.gms.maps.model.LatLng

/**
 * Narrow boundary used by the headless runtime.  The repository owns network
 * retry/backoff and the caller owns delivery and lifecycle generation.
 */
internal interface RadarQuerySource {
    fun liberarSiColgado(): Boolean

    fun puedeConsultar(): Boolean

    fun consultar(
        latitude: Double,
        longitude: Double,
        onResult: (List<RadarRecord>) -> Unit,
        onError: (String) -> Unit,
    )

    fun cancelar()
}

/** Blocking cache boundary; callers must use it from their IO dispatcher. */
internal interface RadarZoneStore {
    fun findNearest(latitude: Double, longitude: Double, nowWallMs: Long): RadarCacheHit?
    fun put(zone: RadarCacheZone): Boolean
}

/*
 * MapRadarCoordinator temporarily consumes the new source contract while it
 * is being retired. These aliases preserve its old field names without making
 * RadarRuntimeController depend on GoogleMap or the overlay.
 */
internal val RadarRecord.posicion: LatLng
    get() = LatLng(latitude, longitude)

internal val RadarRecord.titulo: String
    get() = title
