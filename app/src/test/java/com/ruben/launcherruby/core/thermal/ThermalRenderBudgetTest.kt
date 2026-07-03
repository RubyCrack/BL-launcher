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
}
