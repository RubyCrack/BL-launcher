package com.ruben.launcherruby.ui.home.dashboard

/**
 * Pure JVM mathematical resolver for the semicircular heading/compass tape.
 * Maps 360° global headings to visible screen angles along the 180° upper speedometer arc.
 */
object ClassicCompassTapeResolver {
    const val FOV_HALF_DEGREES = 90f
    const val TOP_ZENITH_DEGREES = 270f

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
