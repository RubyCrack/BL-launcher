package com.ruben.launcherruby.core.thermal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThermalRenderBudgetTest {

    @Test fun normalUsesThirtyFpsInterval() {
        assertEquals(33L, ThermalRenderBudget.intervalMs(ThermalLevel.NORMAL))
    }

    @Test fun warmUsesTwentyFpsInterval() {
        assertEquals(50L, ThermalRenderBudget.intervalMs(ThermalLevel.WARM))
    }

    @Test fun hotDisablesContinuousDecoration() {
        assertNull(ThermalRenderBudget.intervalMs(ThermalLevel.HOT))
    }

    @Test fun intervalWithFloorRespectsMinimumAndWarmThrottle() {
        assertEquals(34L, ThermalRenderBudget.intervalMs(ThermalLevel.NORMAL, 34L))
        assertEquals(50L, ThermalRenderBudget.intervalMs(ThermalLevel.WARM, 34L))
        assertEquals(100L, ThermalRenderBudget.intervalMs(ThermalLevel.WARM, 100L))
        assertNull(ThermalRenderBudget.intervalMs(ThermalLevel.HOT, 34L))
    }

    @Test fun watchdogDiagnosticsEncapsulatesRecordAndClear() {
        val prev = ThermalWatchdogDiagnostics.current()
        try {
            ThermalWatchdogDiagnostics.clear()
            assertNull(ThermalWatchdogDiagnostics.current())
            ThermalWatchdogDiagnostics.record(75, "thermal_zone0:cpu", 1234L)
            val reading = ThermalWatchdogDiagnostics.current()
            assertEquals(75, reading?.temperatureC)
            assertEquals("thermal_zone0:cpu", reading?.sensor)
            assertEquals(1234L, reading?.checkedAtMs)
        } finally {
            ThermalWatchdogDiagnostics.latest = prev
        }
    }
}
