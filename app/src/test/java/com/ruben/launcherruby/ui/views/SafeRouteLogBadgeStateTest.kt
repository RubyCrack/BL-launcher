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
            canLogActive = false,
            perfLogActive = true,
            fpsLogActive = false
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

    @Test fun ownerPhaseIsVisibleDuringPartialStartAndExport() {
        val starting = SafeRouteLogBadgeState.resolve(false, true, false, "STARTING")
        assertEquals("CAN + PERF", starting.label)
        assertTrue(starting.description.contains("iniciando"))
        val stopping = SafeRouteLogBadgeState.resolve(false, false, false, "STOPPING")
        assertEquals("GUARDANDO", stopping.label)
        assertTrue(stopping.description.contains("ambos"))
    }

    @Test fun combinedShowsBothAndStopsBoth() {
        val state = SafeRouteLogBadgeState.resolve(true, true, false)
        assertEquals("CAN + PERF", state.label)
        assertTrue(state.description.contains("CAN y rendimiento"))
        assertTrue(state.actionDescription.contains("ambos"))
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
