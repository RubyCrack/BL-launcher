package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.*
import org.junit.Test

class HomeNeedleSweepControllerTest {
    @Test fun unknownOrInvalidSpeedInhibitsTheSweep() {
        assertFalse(HomeNeedleSweepController.allowsSweep(null, false, ThermalLevel.NORMAL, true))
        assertFalse(HomeNeedleSweepController.allowsSweep(-1, false, ThermalLevel.NORMAL, true))
    }

    @Test fun anyPositiveSpeedInhibitsTheSweep() {
        for (speed in listOf(1, 2, 30, 120)) {
            assertFalse(HomeNeedleSweepController.allowsSweep(speed, false, ThermalLevel.NORMAL, true))
        }
    }

    @Test fun reverseWarmHotAndDisabledMotionInhibitTheSweep() {
        assertFalse(HomeNeedleSweepController.allowsSweep(0, true, ThermalLevel.NORMAL, true))
        assertFalse(HomeNeedleSweepController.allowsSweep(0, false, ThermalLevel.WARM, true))
        assertFalse(HomeNeedleSweepController.allowsSweep(0, false, ThermalLevel.HOT, true))
        assertFalse(HomeNeedleSweepController.allowsSweep(0, false, ThermalLevel.NORMAL, false))
    }

    @Test fun stationaryNormalDashboardCanAnimate() {
        assertTrue(HomeNeedleSweepController.allowsSweep(0, false, ThermalLevel.NORMAL, true))
    }

    @Test fun prohibitedSweepNeverStartsAnAnimatorOrWritesValues() {
        var writes = 0
        var completions = 0
        val controller = HomeNeedleSweepController(
            applyValues = { _, _ -> writes++ },
            currentReading = { NeedleSweepReading(800, 1) },
            isHostDestroyed = { false },
            onCompleted = { completions++ },
            canAnimate = { false }
        )
        assertFalse(controller.start())
        assertFalse(controller.isActive)
        assertEquals(0, writes)
        assertEquals(0, completions)
    }
}
