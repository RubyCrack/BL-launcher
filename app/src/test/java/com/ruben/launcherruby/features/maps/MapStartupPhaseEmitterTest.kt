package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapStartupPhaseEmitterTest {

    @Test
    fun duplicatePhaseIsEmittedOnceAndReleaseSilencesCallbacks() {
        val seen = mutableListOf<StartupMapPhase>()
        val emitter = MapStartupPhaseEmitter { phase, _ -> seen += phase }

        emitter.emit(StartupMapPhase.MAP_READY_START)
        emitter.emit(StartupMapPhase.MAP_READY_START)
        emitter.release()
        emitter.emit(StartupMapPhase.MAP_LOADED)

        assertEquals(listOf(StartupMapPhase.MAP_READY_START), seen)
    }

    @Test
    fun failureKeepsOnlySanitizedExceptionClass() {
        var phase: StartupMapPhase? = null
        var failure: String? = null
        val emitter = MapStartupPhaseEmitter { value, error ->
            phase = value
            failure = error
        }

        emitter.fail(IllegalStateException("private details"))

        assertEquals(StartupMapPhase.FAILED, phase)
        assertEquals("IllegalStateException", failure)
    }

    @Test
    fun onlyFailurePhaseRequiresFallbackRefresh() {
        assertTrue(MapStartupUiPolicy.shouldRefreshFallback(StartupMapPhase.FAILED))
        assertFalse(MapStartupUiPolicy.shouldRefreshFallback(StartupMapPhase.MAP_LOADED))
    }
}
