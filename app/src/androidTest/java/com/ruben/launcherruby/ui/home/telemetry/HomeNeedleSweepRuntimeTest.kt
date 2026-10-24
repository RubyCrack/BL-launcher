package com.ruben.launcherruby.ui.home.telemetry

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HomeNeedleSweepRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun motionReverseAndThermalRestrictionsCancelAnActiveSweepAndRestoreOnce() {
        for (restriction in 0..4) {
            val restored = CountDownLatch(1)
            var restricted = false
            var completions = 0
            lateinit var controller: HomeNeedleSweepController
            instrumentation.runOnMainSync {
                controller = HomeNeedleSweepController(
                    applyValues = { _, speed ->
                        assertEquals("No synthetic speed", 0, speed)
                        restricted = true
                    },
                    currentReading = { NeedleSweepReading(800, 0) },
                    isHostDestroyed = { false },
                    onCompleted = { completions++; restored.countDown() },
                    canAnimate = {
                        HomeNeedleSweepController.allowsSweep(
                            if (restricted && restriction == 0) 1 else 0,
                            restricted && restriction == 1,
                            if (!restricted) ThermalLevel.NORMAL else when (restriction) {
                                2 -> ThermalLevel.WARM
                                3 -> ThermalLevel.HOT
                                else -> ThermalLevel.NORMAL
                            },
                            !(restricted && restriction == 4)
                        )
                    }
                )
                assertTrue(controller.start())
            }
            try {
                assertTrue("Restriction $restriction did not restore the reading", restored.await(4, TimeUnit.SECONDS))
                instrumentation.runOnMainSync {
                    assertFalse(controller.isActive)
                    assertEquals(1, completions)
                    controller.cancelAndRestore()
                    assertEquals(1, completions)
                }
            } finally { instrumentation.runOnMainSync { controller.cancel() } }
        }
    }

    @Test fun pauseRestoresWhileDestructionNeverRendersIntoTheOldHost() = instrumentation.runOnMainSync {
        for (destroy in listOf(false, true)) {
            var destroyed = false
            var restored = 0
            val controller = HomeNeedleSweepController(
                { _, _ -> }, { NeedleSweepReading(800, 0) }, { destroyed }, { restored++ }
            )
            assertTrue(controller.start())
            destroyed = destroy
            if (destroy) controller.cancel() else controller.cancelAndRestore()
            assertFalse(controller.isActive)
            assertEquals(if (destroy) 0 else 1, restored)
        }
    }
}
