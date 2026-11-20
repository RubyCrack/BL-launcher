package com.ruben.launcherruby.features.maps.radar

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

    fun cancelar(preserveBackoff: Boolean)
}

/** Blocking cache boundary; callers must use it from their IO dispatcher. */
internal interface RadarZoneStore {
    fun findNearest(latitude: Double, longitude: Double, nowWallMs: Long): RadarCacheHit?
    fun put(zone: RadarCacheZone): Boolean
}
