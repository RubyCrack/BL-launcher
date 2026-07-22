package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertTrue
import org.junit.Test

class PerfProbeStartupMapTraceTest {

    @Test
    fun traceLinesExposeWaitingStateBeforeMapStarts() {
        val lines = PerfProbe.startupMapTraceLines()

        assertTrue(lines.contains("state=waiting"))
        assertTrue(lines.contains("result=incomplete"))
    }
}
