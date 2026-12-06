package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.*
import org.junit.Test

class CombinedRecordingCoordinatorTest {
    @Test fun individualRecordingClearsCompletedResultButCannotClearOwnedSession() {
        val h = Harness()
        h.coordinator.start()
        assertFalse(h.coordinator.clearCompletedResult())
        h.ready.single()(true)
        h.coordinator.stop()
        h.perfResults.single()(true)
        h.canResults.single()(true)
        assertNotNull(h.coordinator.state.session)
        assertTrue(h.coordinator.clearCompletedResult())
        assertNull(h.coordinator.state.session)
        assertNull(h.coordinator.state.canSaved)
        assertNull(h.coordinator.state.performanceSaved)
    }

    @Test fun doubleStartIsIgnoredAndBothCaptureSameContext() {
        val h = Harness()
        assertTrue(h.coordinator.start())
        assertFalse(h.coordinator.start())
        assertEquals(CombinedRecordingCoordinator.Phase.STARTING, h.coordinator.state.phase)
        assertSame(h.startedPerformance.single(), h.startedCan.single())
        h.ready.single()(true)
        assertEquals(CombinedRecordingCoordinator.Phase.RECORDING, h.coordinator.state.phase)
    }

    @Test fun stopDuringStartStopsBothAndLateReadyCannotReactivate() {
        val h = Harness()
        h.coordinator.start()
        assertTrue(h.coordinator.stop())
        assertFalse(h.coordinator.stop())
        h.ready.single()(true)
        assertEquals(CombinedRecordingCoordinator.Phase.STOPPING, h.coordinator.state.phase)
        assertEquals(listOf("performance", "can"), h.stops)
        h.perfResults.single()(true)
        h.canResults.single()(false)
        assertEquals(CombinedRecordingCoordinator.Phase.IDLE, h.coordinator.state.phase)
        assertEquals(false, h.coordinator.state.canSaved)
        assertEquals(true, h.coordinator.state.performanceSaved)
    }

    @Test fun startFailureRollsBackBothAndKeepsFailureVisible() {
        for (canFails in listOf(true, false)) {
            val h = Harness()
            h.acceptCan = !canFails
            h.acceptPerf = canFails
            assertFalse(h.coordinator.start())
            assertEquals(listOf("performance", "can"), h.stops)
            assertNotNull(h.coordinator.state.error)
            h.canResults.single()(false)
            h.perfResults.single()(true)
            assertEquals(CombinedRecordingCoordinator.Phase.IDLE, h.coordinator.state.phase)
            assertNotNull(h.coordinator.state.error)
        }
    }

    @Test fun asynchronousCanOpenFailureStopsPerformanceToo() {
        val h = Harness()
        h.coordinator.start()
        h.ready.single()(false)
        assertEquals(listOf("performance", "can"), h.stops)
        assertEquals(CombinedRecordingCoordinator.Phase.STOPPING, h.coordinator.state.phase)
    }

    @Test fun oldResultsOrFailureCannotTouchNewSession() {
        val h = Harness()
        h.coordinator.start()
        val oldSession = h.coordinator.state.session!!
        h.ready.single()(true)
        h.coordinator.stop()
        h.canResults.single()(true)
        h.perfResults.single()(true)
        assertTrue(h.coordinator.start())
        val nextSession = h.coordinator.state.session
        h.ready.first()(false)
        h.canResults.first()(false)
        h.perfResults.first()(false)
        h.coordinator.fail(oldSession.id)
        assertEquals(nextSession, h.coordinator.state.session)
        assertEquals(CombinedRecordingCoordinator.Phase.STARTING, h.coordinator.state.phase)
        assertNull(h.coordinator.state.canSaved)
        assertEquals(2, h.stops.size)
    }

    @Test fun stopFailureCannotPreventOtherExporterOrLeaveBusyStateForever() {
        val h = Harness()
        h.throwPerfStop = true
        h.coordinator.start()
        h.ready.single()(true)
        h.coordinator.stop()
        assertEquals(listOf("performance", "can"), h.stops)
        h.canResults.single()(true)
        assertEquals(CombinedRecordingCoordinator.Phase.IDLE, h.coordinator.state.phase)
        assertEquals(false, h.coordinator.state.performanceSaved)
        assertEquals(true, h.coordinator.state.canSaved)
    }

    @Test fun runtimeFailureStopsOwnedSessionAndNewStartsWaitForBothExports() {
        val h = Harness()
        h.coordinator.start()
        h.ready.single()(true)
        h.coordinator.fail(h.coordinator.state.session!!.id)
        assertFalse(h.coordinator.start())
        h.canResults.single()(false)
        assertFalse(h.coordinator.start())
        h.perfResults.single()(true)
        assertTrue(h.coordinator.start())
    }

    @Test fun obdAndPerformanceShareSessionWithoutStartingCan() {
        val h = Harness()
        assertTrue(h.coordinator.start(setOf(DiagnosticSource.OBD, DiagnosticSource.PERFORMANCE)))
        assertEquals(CombinedRecordingCoordinator.Phase.RECORDING, h.coordinator.state.phase)
        assertTrue(h.startedCan.isEmpty())
        assertFalse(h.coordinator.state.session!!.includesCanAndPerformance)
        assertTrue(h.coordinator.stop())
        h.perfResults.single()(true)
        assertEquals(mapOf(DiagnosticSource.OBD to true, DiagnosticSource.PERFORMANCE to true), h.coordinator.state.saved)
    }

    @Test fun emptySelectionIsRejectedAndAsyncObdOpenFailureRollsBackAllSources() {
        val empty = Harness()
        assertFalse(empty.coordinator.start(emptySet()))
        assertEquals(CombinedRecordingCoordinator.Phase.IDLE, empty.coordinator.state.phase)

        val stopped = mutableListOf<DiagnosticSource>()
        var obdReady: ((Boolean) -> Unit)? = null
        val coordinator = CombinedRecordingCoordinator(
            newSession = { DiagnosticSessionContext("obd-fail", 100, DiagnosticSessionContext.Mode.COMBINED, it) },
            startSource = { source, _, ready ->
                if (source == DiagnosticSource.OBD) {
                    obdReady = ready
                } else {
                    ready(true)
                }
                true
            },
            stopSource = { source, _, result ->
                stopped += source
                result(source != DiagnosticSource.OBD)
            }
        )
        assertTrue(coordinator.start(DiagnosticSource.entries.toSet()))
        assertEquals(CombinedRecordingCoordinator.Phase.STARTING, coordinator.state.phase)
        obdReady!!.invoke(false)
        assertEquals(CombinedRecordingCoordinator.Phase.IDLE, coordinator.state.phase)
        assertEquals(DiagnosticSource.entries.toSet(), stopped.toSet())
        assertEquals(false, coordinator.state.saved[DiagnosticSource.OBD])
        assertNotNull(coordinator.state.error)
    }

    @Test fun concurrentStopWhileStartSourceIsInFlightStopsStartedSourceWithoutOrphaning() {
        val stopped = mutableListOf<DiagnosticSource>()
        lateinit var coordinator: CombinedRecordingCoordinator
        coordinator = CombinedRecordingCoordinator(
            newSession = { DiagnosticSessionContext("race", 100, DiagnosticSessionContext.Mode.COMBINED, it) },
            startSource = { source, _, ready ->
                if (source == DiagnosticSource.PERFORMANCE) {
                    coordinator.stop()
                    ready(true)
                }
                true
            },
            stopSource = { source, _, result ->
                stopped += source
                result(true)
            }
        )
        assertFalse(coordinator.start(setOf(DiagnosticSource.PERFORMANCE)))
        assertEquals(CombinedRecordingCoordinator.Phase.IDLE, coordinator.state.phase)
        assertEquals(2, stopped.size)
    }

    @Test fun allSevenSelectionsStartAndStopExactlyTheirSources() {
        val all = DiagnosticSource.entries
        for (mask in 1 until (1 shl all.size)) {
            val selected = all.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
            val started = mutableSetOf<DiagnosticSource>()
            val stopped = mutableSetOf<DiagnosticSource>()
            val coordinator = CombinedRecordingCoordinator(
                newSession = { DiagnosticSessionContext("selection-$mask", 100, DiagnosticSessionContext.Mode.COMBINED, it) },
                startSource = { source, session, ready ->
                    assertEquals(selected, session.sources)
                    started += source
                    ready(true)
                    true
                },
                stopSource = { source, _, result -> stopped += source; result(true) }
            )
            assertTrue(coordinator.start(selected))
            assertEquals(CombinedRecordingCoordinator.Phase.RECORDING, coordinator.state.phase)
            assertTrue(coordinator.stop())
            assertEquals(CombinedRecordingCoordinator.Phase.IDLE, coordinator.state.phase)
            assertEquals(selected, started)
            assertEquals(selected, stopped)
            assertEquals(selected.associateWith { true }, coordinator.state.saved)
        }
    }

    private class Harness {
        var acceptCan = true
        var acceptPerf = true
        var throwPerfStop = false
        private var generation = 0
        val startedCan = mutableListOf<DiagnosticSessionContext>()
        val startedPerformance = mutableListOf<DiagnosticSessionContext>()
        val ready = mutableListOf<(Boolean) -> Unit>()
        val stops = mutableListOf<String>()
        val canResults = mutableListOf<(Boolean) -> Unit>()
        val perfResults = mutableListOf<(Boolean) -> Unit>()
        val coordinator = CombinedRecordingCoordinator(
            newSession = { sources ->
                DiagnosticSessionContext("session-${++generation}", 1000L, DiagnosticSessionContext.Mode.COMBINED, sources)
            },
            startSource = { source, session, callback ->
                when (source) {
                    DiagnosticSource.PERFORMANCE -> {
                        startedPerformance += session
                        if (acceptPerf) callback(true)
                        acceptPerf
                    }
                    DiagnosticSource.CAN -> { startedCan += session; ready += callback; acceptCan }
                    DiagnosticSource.OBD -> { callback(true); true }
                }
            },
            stopSource = { source, _, callback ->
                when (source) {
                    DiagnosticSource.PERFORMANCE -> {
                        stops += "performance"
                        if (throwPerfStop) throw IllegalStateException("export")
                        perfResults += callback
                    }
                    DiagnosticSource.CAN -> { stops += "can"; canResults += callback }
                    DiagnosticSource.OBD -> { stops += "obd"; callback(true) }
                }
            }
        )
    }
}
