package com.ruben.launcherruby.ui.home.dashboard

import kotlin.math.abs

/**
 * Pure JVM mathematical resolver for the semicircular heading/compass tape.
 * Maps 360° global headings to visible screen angles along the 180° upper speedometer arc.
 */
object ClassicCompassTapeResolver {
    const val FOV_HALF_DEGREES = 90f
    const val TOP_ZENITH_DEGREES = 270f

    data class CompassMarker(
        val headingDegrees: Int,
        val label: String,
        val isMajor: Boolean,
        val isNorth: Boolean
    )

    val MARKERS: List<CompassMarker> = listOf(
        CompassMarker(0, "N", isMajor = true, isNorth = true),
        CompassMarker(30, "30", isMajor = false, isNorth = false),
        CompassMarker(60, "60", isMajor = false, isNorth = false),
        CompassMarker(90, "E", isMajor = true, isNorth = false),
        CompassMarker(120, "120", isMajor = false, isNorth = false),
        CompassMarker(150, "150", isMajor = false, isNorth = false),
        CompassMarker(180, "S", isMajor = true, isNorth = false),
        CompassMarker(210, "210", isMajor = false, isNorth = false),
        CompassMarker(240, "240", isMajor = false, isNorth = false),
        CompassMarker(270, "O", isMajor = true, isNorth = false),
        CompassMarker(300, "300", isMajor = false, isNorth = false),
        CompassMarker(330, "330", isMajor = false, isNorth = false)
    )

    data class VisibleItem(
        val label: String,
        val screenAngleDegrees: Float,
        val alphaFraction: Float,
        val isMajor: Boolean,
        val isNorth: Boolean
    )

    data class VisibleTick(
        val screenAngleDegrees: Float,
        val alphaFraction: Float,
        val isMajor: Boolean
    )

    fun deltaDegrees(targetAngle: Float, currentBearing: Float): Float {
        var delta = (targetAngle - currentBearing) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }

    fun resolveVisibleMarkers(currentBearing: Float): List<VisibleItem> {
        val list = mutableListOf<VisibleItem>()
        for (m in MARKERS) {
            val delta = deltaDegrees(m.headingDegrees.toFloat(), currentBearing)
            if (abs(delta) <= FOV_HALF_DEGREES) {
                val screenAngle = TOP_ZENITH_DEGREES + delta
                val normalizedAbs = abs(delta) / FOV_HALF_DEGREES
                val alpha = (1f - normalizedAbs * normalizedAbs).coerceIn(0f, 1f)
                list.add(
                    VisibleItem(
                        label = m.label,
                        screenAngleDegrees = screenAngle,
                        alphaFraction = alpha,
                        isMajor = m.isMajor,
                        isNorth = m.isNorth
                    )
                )
            }
        }
        return list
    }

    fun resolveVisibleTicks(currentBearing: Float): List<VisibleTick> {
        val list = mutableListOf<VisibleTick>()
        for (deg in 0 until 360 step 10) {
            val delta = deltaDegrees(deg.toFloat(), currentBearing)
            if (abs(delta) <= FOV_HALF_DEGREES) {
                val screenAngle = TOP_ZENITH_DEGREES + delta
                val normalizedAbs = abs(delta) / FOV_HALF_DEGREES
                val alpha = (1f - normalizedAbs * normalizedAbs).coerceIn(0f, 1f)
                list.add(
                    VisibleTick(
                        screenAngleDegrees = screenAngle,
                        alphaFraction = alpha,
                        isMajor = (deg % 30 == 0)
                    )
                )
            }
        }
        return list
    }
}
