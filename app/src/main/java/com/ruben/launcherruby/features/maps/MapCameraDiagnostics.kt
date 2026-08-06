package com.ruben.launcherruby.features.maps

internal class MapCameraDiagnostics(
    private val isAcceptingEvents: () -> Boolean,
    private val log: (String) -> Unit
) {
    fun cameraProfileChanged(profile: MapCameraProfile) {
        if (!isAcceptingEvents()) return
        log(
            "MAP_CAMERA_PROFILE zoom=${profile.zoom} forwardM=${profile.forwardDistanceM} " +
                "lookAhead=${profile.usesDirectionalFollow} tilt=${profile.tiltDegrees}"
        )
    }

    fun autoCenterTransition(transition: MapAutoCenterTransition) {
        if (!isAcceptingEvents()) return
        log("MAP_AUTO_CENTER action=${transition.diagnosticAction}")
    }
}
