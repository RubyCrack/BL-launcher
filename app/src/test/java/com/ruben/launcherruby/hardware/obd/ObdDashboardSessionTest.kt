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
    @Test fun screensShareOneConnectionAcrossHandoffsUntilTheLastScreenLeaves() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true))
        var opened = 0
        var closed = 0
        val session = ObdDashboardSession(backgroundScope, adapter, power) {
            flow {
                try {
                    emit(ObdDashboardReading(rpm = ++opened))
                    awaitCancellation()
                } finally {
                    closed++
                }
            }
        }
        val performance = backgroundScope.launch { session.readings.collect {} }
        runCurrent()
        performance.cancel()
        advanceTimeBy(500)
        val settings = backgroundScope.launch { session.readings.collect {} }
        runCurrent()
        assertEquals(1, session.readings.value?.rpm)
        assertEquals(0, closed)

        val backToPerformance = backgroundScope.launch { session.readings.collect {} }
        runCurrent()
        settings.cancel()
        advanceTimeBy(1_001)
        assertEquals(1, opened)
        assertEquals(0, closed)
        backToPerformance.cancel()
        advanceTimeBy(1_001)
        assertEquals(1, closed)
        assertNull(session.readings.value)
    }

    @Test fun manualOperationWaitsForTransportCleanupAndDisableBypassesHandoff() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true))
        var open = false
        val session = ObdDashboardSession(backgroundScope, adapter, power) {
            flow {
                open = true
                try {
                    emit(ObdDashboardReading(rpm = 600))
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(200) }
                    open = false
                }
            }
        }
        val screen = backgroundScope.launch { session.readings.collect {} }
        runCurrent()
        assertEquals(600, session.readings.value?.rpm)
        var operationRan = false
        backgroundScope.launch {
            session.pausePolling {
                assertEquals(false, open)
                operationRan = true
            }
        }
        runCurrent()
        assertNull(session.readings.value)
        assertEquals(false, operationRan)
        advanceTimeBy(201)
        assertEquals(true, operationRan)
        assertEquals(600, session.readings.value?.rpm)

        screen.cancel()
        runCurrent()
        adapter.value = null
        advanceTimeBy(201)
        assertEquals(false, open)
        assertNull(session.readings.value)
    }

    @Test fun overlappingPausePollingKeepsPollingStoppedUntilLastCallerFinishes() = runTest {
        val adapter = MutableStateFlow<String?>("ELM")
        val power = MutableStateFlow(McuState(powerAwake = true))
        var open = false
        val session = ObdDashboardSession(backgroundScope, adapter, power) {
            flow {
                open = true
                try {
                    emit(ObdDashboardReading(rpm = 900))
                    awaitCancellation()
                } finally {
                    open = false
                }
            }
        }
        val screen = backgroundScope.launch { session.readings.collect {} }
        runCurrent()
        assertEquals(900, session.readings.value?.rpm)

        val firstDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        val secondDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        val first = backgroundScope.launch { session.pausePolling { firstDone.await() } }
        val second = backgroundScope.launch { session.pausePolling { secondDone.await() } }
        runCurrent()
        assertEquals(false, open)

        firstDone.complete(Unit)
        runCurrent()
        assertEquals(false, open)
        assertNull(session.readings.value)

        secondDone.complete(Unit)
        runCurrent()
        first.join(); second.join()
        assertEquals(true, open)
        assertEquals(900, session.readings.value?.rpm)
        screen.cancel()
    }
}
