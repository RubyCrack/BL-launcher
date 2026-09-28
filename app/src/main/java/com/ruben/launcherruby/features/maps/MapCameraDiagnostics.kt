package com.ruben.launcherruby.features.maps

internal class MapCameraDiagnostics(
    private val isAcceptingEvents: () -> Boolean,
    private val log: (String) -> Unit
) {
    fun cameraProfileChanged(
        profile: MapCameraProfile,
        gpsSpeedKmh: Float = Float.NaN,
        effectiveSpeedKmh: Float = Float.NaN
    ) {
        if (!isAcceptingEvents()) return
        log(
            "MAP_CAMERA_PROFILE gpsKmh=${gpsSpeedKmh.toDiagnosticSpeed()} " +
                "effectiveKmh=${effectiveSpeedKmh.toDiagnosticSpeed()} zoom=${profile.zoom} " +
                "forwardM=${profile.forwardDistanceM} " +
                "lookAhead=${profile.usesDirectionalFollow} tilt=${profile.tiltDegrees}"
        )
    }

    private fun Float.toDiagnosticSpeed(): String =
        if (isFinite()) "%.1f".format(java.util.Locale.US, this) else "--"

    fun autoCenterTransition(transition: MapAutoCenterTransition) {
        if (!isAcceptingEvents()) return
        log("MAP_AUTO_CENTER action=${transition.diagnosticAction}")
    }
}
