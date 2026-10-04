package com.ruben.launcherruby.features.maps

internal enum class MapCameraProfileUpdateDecision {
    UNCHANGED,
    CAMERA_FRAME_HANDLES_CHANGE,
    FORCE_CAMERA_UPDATE;

}

/** Bounds profile-only camera refreshes to one update per quantized transition. */
internal class MapCameraProfileUpdateGate {
    private var initialized = false
    private var lastZoom = 0f
    private var lastTilt = 0f
    private var lastDirectionalFollow = false

    fun resolve(
        profile: MapCameraProfile,
        cameraFrameHandledOrPending: Boolean
    ): MapCameraProfileUpdateDecision {
        val changed = !initialized ||
            profile.zoom != lastZoom ||
            profile.tiltDegrees != lastTilt ||
            profile.usesDirectionalFollow != lastDirectionalFollow
        if (!changed) return MapCameraProfileUpdateDecision.UNCHANGED

        return if (cameraFrameHandledOrPending) {
            recordApplied(profile)
            MapCameraProfileUpdateDecision.CAMERA_FRAME_HANDLES_CHANGE
        } else {
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE
        }
    }

    fun recordApplied(profile: MapCameraProfile) {
        initialized = true
        lastZoom = profile.zoom
        lastTilt = profile.tiltDegrees
        lastDirectionalFollow = profile.usesDirectionalFollow
    }
}
