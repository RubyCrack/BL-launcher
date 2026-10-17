package com.ruben.launcherruby.hardware.canbus.diagnostics

import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CanCallbackCounterTest {
    @Test fun concurrentCallbacksKeepReceivedAndOutcomeCounts() {
        val counter = CanCallbackCounter()
        val pool = Executors.newFixedThreadPool(4)
        try {
            repeat(4) { outcome ->
                pool.execute {
                    repeat(1000) {
                        counter.receive()
                        when (outcome) {
                            0 -> counter.decoded()
                            1 -> counter.absent()
                            2 -> counter.invalid()
                        }
                    }
                }
            }
            pool.shutdown()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
            assertEquals(CanCallbackCounter.Snapshot(4000, 1000, 1000, 1000), counter.snapshot())
        } finally { pool.shutdownNow() }
    }

    @Test fun diagnosticsExposeEachOutcomeWithoutChangingLegacyCounts() {
        val diagnostic = JancarCanBusClient.CallbackDiagnostics(
            counts = mapOf("DASHBOARD" to 3),
            outcomes = mapOf("DASHBOARD" to JancarCanBusClient.CallbackOutcome(1, 1, 1))
        )
        assertEquals(listOf("CALLBACK_OUTCOME family=DASHBOARD received=3 decoded=1 null=1 invalid=1"), diagnostic.outcomeLines())
    }
}
