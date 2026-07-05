package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticEventCounterTest {

    @Test fun summaryOrdersMostFrequentEvents() {
        val counter = DiagnosticEventCounter()
        repeat(3) { counter.record("ICAR_SAMPLE value=1") }
        repeat(2) { counter.record("GPS_SAMPLE value=2") }
        counter.record("SESSION_START")

        assertEquals("ICAR_SAMPLE=3,GPS_SAMPLE=2", counter.summary(limit = 2))
    }

    @Test fun resetClearsCounts() {
        val counter = DiagnosticEventCounter()
        counter.record("SESSION_START")
        counter.reset()
        assertEquals("none", counter.summary())
    }
}
