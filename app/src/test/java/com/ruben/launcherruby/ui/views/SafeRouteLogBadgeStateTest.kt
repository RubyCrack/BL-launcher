package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.diagnostics.recording.CombinedRecordingCoordinator
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSource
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
        assertTrue(state.actionDescription.contains("detener"))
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
        val starting = SafeRouteLogBadgeState.resolve(false, true, false, CombinedRecordingCoordinator.Phase.STARTING)
        assertEquals("CAN + PERF", starting.label)
        assertTrue(starting.description.contains("iniciando"))
        val stopping = SafeRouteLogBadgeState.resolve(false, false, false, CombinedRecordingCoordinator.Phase.STOPPING)
        assertEquals("GUARDANDO", stopping.label)
        assertTrue(stopping.description.contains("ambos"))
    }

    @Test fun combinedShowsBothAndStopsBoth() {
        val state = SafeRouteLogBadgeState.resolve(true, true, false)
        assertEquals("CAN + PERF", state.label)
        assertTrue(state.description.contains("CAN y rendimiento"))
        assertTrue(state.actionDescription.contains("ambos"))
    }

    @Test fun sourcesFollowCanonicalOrderAndReflectAllAndPhases() {
        val reversed = SafeRouteLogBadgeState.resolve(
            canLogActive = true,
            perfLogActive = true,
            fpsLogActive = false,
            combinedPhase = CombinedRecordingCoordinator.Phase.RECORDING,
            sources = linkedSetOf(DiagnosticSource.PERFORMANCE, DiagnosticSource.CAN)
        )
        assertEquals("CAN + PERF", reversed.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Active, reversed.tone)

        val all = SafeRouteLogBadgeState.resolve(
            canLogActive = true,
            perfLogActive = true,
            fpsLogActive = false,
            combinedPhase = CombinedRecordingCoordinator.Phase.RECORDING,
            sources = DiagnosticSource.entries.toSet()
        )
        assertEquals("TODOS REC", all.label)

        val singleCan = SafeRouteLogBadgeState.resolve(
            canLogActive = true,
            perfLogActive = false,
            fpsLogActive = false,
            combinedPhase = CombinedRecordingCoordinator.Phase.RECORDING,
            sources = setOf(DiagnosticSource.CAN)
        )
        assertEquals("CAN", singleCan.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Can, singleCan.tone)

        val starting = SafeRouteLogBadgeState.resolve(
            canLogActive = false,
            perfLogActive = false,
            fpsLogActive = false,
            combinedPhase = CombinedRecordingCoordinator.Phase.STARTING,
            sources = setOf(DiagnosticSource.OBD)
        )
        assertEquals("INICIANDO", starting.label)
        assertEquals("esperar", starting.actionDescription)
    }

    @Test fun idleSessionUsesOffLabel() {
        val state = SafeRouteLogBadgeState.resolve(
            canLogActive = false,
            perfLogActive = false,
            fpsLogActive = false
        )

        assertEquals("REGISTROS", state.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Idle, state.tone)
    }
}
