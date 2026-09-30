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

    fun deltaDegrees(targetAngle: Float, currentBearing: Float): Float {
        var delta = (targetAngle - currentBearing) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }


}
