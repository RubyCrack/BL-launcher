package com.ruben.launcherruby.ui.home.dashboard

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure JVM mathematical resolver for the semicircular heading/compass tape.
 * Maps 360° global headings to visible screen angles along the 180° upper speedometer arc.
 */
object ClassicCompassTapeResolver {
    const val FOV_HALF_DEGREES = 90f
    const val TOP_ZENITH_DEGREES = 270f

    // Essential text stays opaque; only decorative ticks fade at the periphery.
    fun labelAlpha(delta: Float, halfFov: Float = 60f): Int =
        if (delta.isFinite() && abs(delta) <= halfFov) 255 else 0

    fun labelHalfFov(labelRadius: Float, minimumRise: Float): Float {
        if (labelRadius <= 0f || minimumRise > labelRadius) return -1f
        return Math.toDegrees(acos((minimumRise / labelRadius).coerceIn(-1f, 1f)).toDouble()).toFloat().coerceAtMost(60f)
    }

    fun normalize(bearing: Float?): Float? =
        bearing?.takeIf { it.isFinite() }?.let { ((it % 360f) + 360f) % 360f }

    fun interpolate(from: Float, to: Float, fraction: Float): Float =
        ((from + deltaDegrees(to, from) * fraction) % 360f + 360f) % 360f

    inline fun project(delta: Float, action: (cosA: Float, sinA: Float, tickAlpha: Int) -> Unit) {
        if (!delta.isFinite() || abs(delta) > FOV_HALF_DEGREES) return
        val normalized = abs(delta) / FOV_HALF_DEGREES
        val alpha = ((1f - normalized * normalized) * 130f).toInt().coerceIn(0, 130)
        val angle = Math.toRadians((TOP_ZENITH_DEGREES + delta).toDouble())
        action(cos(angle).toFloat(), sin(angle).toFloat(), alpha)
    }

    data class CompassMarker(
        val headingDegrees: Float,
        val label: String,
        val isNorth: Boolean
    )

    val MARKERS: Array<CompassMarker> = arrayOf(
        CompassMarker(0f, "N", isNorth = true),
        CompassMarker(30f, "30", isNorth = false),
        CompassMarker(60f, "60", isNorth = false),
        CompassMarker(90f, "E", isNorth = false),
        CompassMarker(120f, "120", isNorth = false),
        CompassMarker(150f, "150", isNorth = false),
        CompassMarker(180f, "S", isNorth = false),
        CompassMarker(210f, "210", isNorth = false),
        CompassMarker(240f, "240", isNorth = false),
        CompassMarker(270f, "O", isNorth = false),
        CompassMarker(300f, "300", isNorth = false),
        CompassMarker(330f, "330", isNorth = false)
    )

    fun deltaDegrees(targetAngle: Float, currentBearing: Float): Float {
        var delta = (targetAngle - currentBearing) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }
}
