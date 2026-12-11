package com.ruben.launcherruby.hardware.obd

import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ObdDashboardSessionTest {
    @Test fun phasesAndReadingsResetTogetherOnPowerLoss() = runTest {
        val power = MutableStateFlow(McuState(powerAwake = true))
        val upstream = MutableStateFlow<ObdLiveState?>(ObdLiveState(ObdLiveStage.CONNECTING))
        val session = ObdDashboardSession(backgroundScope, MutableStateFlow("ELM"), power) { _, _ -> upstream }
        val screen = backgroundScope.launch { session.states.collect {} }
        runCurrent()
        assertEquals(ObdLiveStage.CONNECTING, session.states.value.stage)
        upstream.value = ObdLiveState(ObdLiveStage.CHECKING_ECU)
        runCurrent()
        assertEquals(ObdLiveStage.CHECKING_ECU, session.states.value.stage)
        upstream.value = ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 900))
        runCurrent()
        assertEquals(900, session.states.value.reading?.rpm)
        power.value = power.value.copy(powerAwake = false)
        runCurrent()
        assertEquals(ObdLiveState.unavailable, session.states.value)
        screen.cancel()
    }

    @Test fun screensShareOneConnectionEvenWhenNoScreenObservesIt() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true))
        var opened = 0
        var closed = 0
        val session = ObdDashboardSession(backgroundScope, adapter, power) { _, _ ->
            flow {
                try {
                    emit(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = ++opened)))
                    awaitCancellation()
                } finally {
                    closed++
                }
            }
        }
        val performance = backgroundScope.launch { session.states.collect {} }
        runCurrent()
        performance.cancel()
        advanceTimeBy(5_000)
        val settings = backgroundScope.launch { session.states.collect {} }
        runCurrent()
        assertEquals(1, session.states.value.reading?.rpm)
        assertEquals(0, closed)

        val backToPerformance = backgroundScope.launch { session.states.collect {} }
        runCurrent()
        settings.cancel()
        advanceTimeBy(1_001)
        assertEquals(1, opened)
        assertEquals(0, closed)
        backToPerformance.cancel()
        advanceTimeBy(1_001)
        assertEquals(0, closed)
        assertEquals(1, session.states.value.reading?.rpm)
        adapter.value = null
        runCurrent()
        assertEquals(1, closed)
        assertNull(session.states.value.reading)
    }

    @Test fun manualOperationWaitsForTransportCleanupAndDisableBypassesHandoff() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true))
        var open = false
        val session = ObdDashboardSession(backgroundScope, adapter, power) { _, _ ->
            flow {
                open = true
                try {
                    emit(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 600)))
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(200) }
                    open = false
                }
            }
        }
        val screen = backgroundScope.launch { session.states.collect {} }
        runCurrent()
        assertEquals(600, session.states.value.reading?.rpm)
        var operationRan = false
        backgroundScope.launch {
            session.pausePolling {
                assertEquals(false, open)
                operationRan = true
            }
        }
        runCurrent()
        assertNull(session.states.value.reading)
        assertEquals(false, operationRan)
        advanceTimeBy(201)
        assertEquals(true, operationRan)
        assertEquals(600, session.states.value.reading?.rpm)

        screen.cancel()
        runCurrent()
        adapter.value = null
        advanceTimeBy(201)
        assertEquals(false, open)
        assertNull(session.states.value.reading)
    }

    @Test fun fapRetriesAfterReverseAndRemembersTheAcceptedAttemptAcrossPollingPauses() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true, powerRevision = 1, reverseActive = true))
        val session = ObdDashboardSession(backgroundScope, adapter, power) { _, _ ->
            flow { awaitCancellation() }
        }
        runCurrent()
        val fap = session.fap
        assertEquals(false, fap.canReadAutomatically("ELM", 1))
        assertEquals(false, fap.publish("ELM", 1, C4FapResult.Unavailable))

        power.value = power.value.copy(reverseActive = false)
        assertEquals(true, fap.canReadAutomatically("ELM", 1))
        val reading = C4FapReading(true, 226, 224, 4.045, 5, 12, 12_000)
        session.pausePolling {
            assertEquals(true, fap.publish("ELM", 1, C4FapResult.Success(reading)))
        }
        runCurrent()
        assertEquals(false, fap.canReadAutomatically("ELM", 1))
        assertEquals(true, fap.publish("ELM", 1, C4FapResult.TimedOut))
        val snapshot = requireNotNull(fap.current())
        assertEquals(C4FapResult.TimedOut, snapshot.result)
        assertEquals(reading, snapshot.lastReading?.copy(readAtMillis = 0))
        val log = ObdDiagnosticRecording.fapSnapshotLine(snapshot)
        assertEquals(true, log.contains("result=TimedOut"))
        assertEquals(true, log.contains("readingUtc="))
        assertEquals(true, log.contains("distanceSinceRegenerationKm=226"))

        power.value = power.value.copy(powerRevision = 2)
        assertNull(fap.current())
        assertEquals(false, fap.publish("ELM", 1, C4FapResult.Success(reading)))
        assertEquals(true, fap.canReadAutomatically("ELM", 2))
        adapter.value = "OTHER"
        runCurrent()
        assertEquals(false, fap.publish("ELM", 2, C4FapResult.Success(reading)))
        assertEquals(true, fap.canReadAutomatically("OTHER", 2))
    }

    @Test fun overlappingPausePollingKeepsPollingStoppedUntilLastCallerFinishes() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true))
        var open = false
        val session = ObdDashboardSession(backgroundScope, adapter, power) { _, _ ->
            flow {
                open = true
                try {
                    emit(ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 900)))
                    awaitCancellation()
                } finally {
                    open = false
                }
            }
        }
        val screen = backgroundScope.launch { session.states.collect {} }
        runCurrent()
        assertEquals(900, session.states.value.reading?.rpm)

        val firstDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        val secondDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        val first = backgroundScope.launch { session.pausePolling { firstDone.await() } }
        val second = backgroundScope.launch { session.pausePolling { secondDone.await() } }
        runCurrent()
        assertEquals(false, open)

        firstDone.complete(Unit)
        runCurrent()
        assertEquals(false, open)
        assertNull(session.states.value.reading)

        secondDone.complete(Unit)
        runCurrent()
        first.join(); second.join()
        assertEquals(true, open)
        assertEquals(900, session.states.value.reading?.rpm)
        screen.cancel()
    }
}
