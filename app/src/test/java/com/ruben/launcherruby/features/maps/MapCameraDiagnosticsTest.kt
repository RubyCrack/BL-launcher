package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCameraDiagnosticsTest {

    @Test
    fun diagnosticsRemainSilentWhileRecorderIsNotAcceptingEvents() {
        val events = mutableListOf<String>()
        val diagnostics = MapCameraDiagnostics(
            isAcceptingEvents = { false },
            log = events::add
        )

        diagnostics.cameraProfileChanged(MapCameraPolicy().resolve(90f))
        diagnostics.autoCenterTransition(MapAutoCenterTransition.PAUSE)

        assertTrue(events.isEmpty())
    }

    @Test
    fun diagnosticsDescribeProfileAndEveryRequiredAutoCenterReason() {
        val events = mutableListOf<String>()
        val diagnostics = MapCameraDiagnostics(
            isAcceptingEvents = { true },
            log = events::add
        )

        diagnostics.cameraProfileChanged(
            profile = MapCameraPolicy().resolve(90f),
            gpsSpeedKmh = 90f,
            effectiveSpeedKmh = 90f
        )
        diagnostics.autoCenterTransition(MapAutoCenterTransition.PAUSE)
        diagnostics.autoCenterTransition(MapAutoCenterTransition.EXPIRY)
        diagnostics.autoCenterTransition(MapAutoCenterTransition.MANUAL_RESUME)

        assertEquals(
            listOf(
                "MAP_CAMERA_PROFILE gpsKmh=90.0 effectiveKmh=90.0 zoom=16.1 forwardM=60.0 lookAhead=true tilt=0.0",
                "MAP_AUTO_CENTER action=pause",
                "MAP_AUTO_CENTER action=expiry",
                "MAP_AUTO_CENTER action=manual_resume"
            ),
            events
        )
    }
}
