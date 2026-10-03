package com.ruben.launcherruby.hardware.canbus.diagnostics

import org.junit.Assert.*
import org.junit.Test

class DiagnosticRecordingCostTest {
    @Test fun queueTotalsSurviveDrainUntilStopAndDoNotLeakToNextSession() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(2) { queue.add(it) }
        val first = admission.start {}!!
        queue.removeFirst().run()
        assertTrue(admission.log("a") { _, _ -> })
        assertTrue(admission.log("b") { _, _ -> })
        assertFalse(admission.log("c") { _, _ -> })
        var stopped: DiagnosticSessionAdmission.Stats? = null
        admission.stop { token -> stopped = admission.stats(token) }
        while(queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(2L, stopped!!.admitted)
        assertEquals(1L, stopped!!.dropped)
        assertEquals(2, stopped!!.highWater)
        assertNull(admission.stats(first))
        val next = admission.start {}!!
        assertEquals(0L, admission.stats(next)!!.admitted)
    }

    @Test fun writerCountersAreBoundedAccumulatorsWithClearUnits() {
        val cost = DiagnosticWriterCost()
        cost.write(100, 2_000_000)
        cost.write(50, 1_000_000)
        cost.flush(4_000_000)
        assertEquals(2L, cost.lines)
        assertEquals(150L, cost.characters)
        assertTrue(cost.reportLine().contains("writeMs=3"))
        assertTrue(cost.reportLine().contains("flushMs=4"))
        assertTrue(cost.reportLine().contains("scope=before_footer"))
    }
}
