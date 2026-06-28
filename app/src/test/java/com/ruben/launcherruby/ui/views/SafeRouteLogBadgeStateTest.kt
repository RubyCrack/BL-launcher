package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeRouteLogBadgeStateTest {

    @Test fun fpsSessionShowsFpsLabelAndSettingsAction() {
        val state = SafeRouteLogBadgeState.resolve(
            canLogActive = false,
            perfLogActive = false,
            fpsLogActive = true
        )

        assertEquals("FPS REC", state.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Active, state.tone)
        assertTrue(state.description.contains("FPS"))
        assertTrue(state.actionDescription.contains("Ajustes"))
    }

    @Test fun perfSessionStillUsesPerformanceStopAction() {
        val state = SafeRouteLogBadgeState.resolve(
            canLogActive = true,
            perfLogActive = true,
            fpsLogActive = true
        )

        assertEquals("REC ● PERF", state.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Active, state.tone)
        assertTrue(state.actionDescription.contains("detener"))
        assertTrue(state.description.contains("CAN apagado"))
    }

    @Test fun canOnlySessionUsesCanTone() {
        val state = SafeRouteLogBadgeState.resolve(
            canLogActive = true,
            perfLogActive = false,
            fpsLogActive = false
        )

        assertEquals("CAN REC", state.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Can, state.tone)
    }

    @Test fun idleSessionUsesOffLabel() {
        val state = SafeRouteLogBadgeState.resolve(
            canLogActive = false,
            perfLogActive = false,
            fpsLogActive = false
        )

        assertEquals("LOG OFF", state.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Idle, state.tone)
    }
}
