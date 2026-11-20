package com.ruben.launcherruby.features.maps

/** Canonical coordinate validation and angular wrap utilities shared across map subsystems. */
internal object GeoMath {
    fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

    fun wrap360(deg: Float): Float {
        val w = deg % 360f
        return if (w < 0f) w + 360f else w
    }

    fun wrap180(deg: Float): Float {
        var d = (deg + 180f) % 360f
        if (d < 0f) d += 360f
        return d - 180f
    }

    fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float = wrap180(toDeg - fromDeg)
}
