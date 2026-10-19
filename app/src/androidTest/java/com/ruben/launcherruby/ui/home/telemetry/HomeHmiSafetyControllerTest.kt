package com.ruben.launcherruby.ui.home.telemetry

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeHmiSafetyControllerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val previousHealth = LauncherEventBus.health.value
    private val previousReading = ThermalWatchdogDiagnostics.latest

    @After fun restoreThermalState() {
        instrumentation.runOnMainSync {
            LauncherEventBus.updateThermal(previousHealth.thermalLevel, previousHealth.thermalTempC)
            ThermalWatchdogDiagnostics.latest = previousReading
        }
    }

    @Test fun disablingClearsWarmAndHotRestrictionsBeforeHomeReappliesItsBudget() {
        instrumentation.runOnMainSync {
            for (initialLevel in listOf(ThermalLevel.WARM, ThermalLevel.HOT)) {
                LauncherEventBus.updateThermal(initialLevel, 80)
                ThermalWatchdogDiagnostics.latest = ThermalWatchdogDiagnostics.Reading(80, "cpu", 1L)
                val levels = mutableListOf<ThermalLevel>()
                val warnings = mutableListOf<Boolean>()
                val budget = budget(levels, warnings)
                budget.reaplicarSinMovimiento()
                val controller = HomeHmiSafetyController(instrumentation.targetContext, budget::onThermalUpdate)

                controller.setWatchdogEnabled(false)
                budget.reaplicar()

                assertEquals(ThermalLevel.NORMAL, LauncherEventBus.health.value.thermalLevel)
                assertFalse(LauncherEventBus.health.value.thermalActive)
                assertNull(LauncherEventBus.health.value.thermalTempC)
                assertNull(ThermalWatchdogDiagnostics.latest)
                assertEquals(ThermalLevel.NORMAL, budget.level)
                assertEquals(ThermalLevel.NORMAL, levels.last())
                assertEquals(false, warnings.last())
            }
        }
    }

    @Test fun disablingDoesNotRestoreMotionSuppressedByDrivingOrReverse() {
        instrumentation.runOnMainSync {
            for (reverse in listOf(false, true)) {
                LauncherEventBus.updateThermal(ThermalLevel.HOT, 80)
                var restores = 0
                val budget = budget(reverse = reverse, restore = { restores++ })
                if (!reverse) budget.onSpeedChanged(50)
                val controller = HomeHmiSafetyController(instrumentation.targetContext, budget::onThermalUpdate)

                controller.setWatchdogEnabled(false)
                budget.reaplicar()

                assertEquals(ThermalLevel.NORMAL, budget.level)
                assertEquals(0, restores)
                assertEquals(!reverse, budget.motionSuppressedBySpeed)
            }
        }
    }

    @Test fun disabledWatchdogDoesNotSampleAndReenablingRequiresFreshHistory() {
        instrumentation.runOnMainSync {
            runBlocking {
                LauncherEventBus.updateThermal(ThermalLevel.NORMAL, null)
                var samples = 0
                val controller = HomeHmiSafetyController(instrumentation.targetContext, { _, _ -> }, sample = {
                    samples++
                    ThermalZonePolicy.Reading(72, "cpu", "thermal_zone0")
                })
                repeat(2) { controller.checkThermalHealth() }
                controller.setWatchdogEnabled(false)
                controller.checkThermalHealth()
                assertEquals(2, samples)

                controller.setWatchdogEnabled(true)
                repeat(2) { controller.checkThermalHealth() }
                assertEquals(ThermalLevel.NORMAL, LauncherEventBus.health.value.thermalLevel)
                controller.checkThermalHealth()
                assertEquals(ThermalLevel.WARM, LauncherEventBus.health.value.thermalLevel)
            }
        }
    }

    @Test fun pendingReadingCannotPublishAfterDisablingAndReenabling() {
        instrumentation.runOnMainSync {
            runBlocking {
                LauncherEventBus.updateThermal(ThermalLevel.HOT, 80)
                val reading = CompletableDeferred<ThermalZonePolicy.Reading?>()
                val updates = mutableListOf<ThermalLevel>()
                val controller = HomeHmiSafetyController(instrumentation.targetContext,
                    { level, _ -> updates += level }, sample = { reading.await() })
                val pending = async(start = CoroutineStart.UNDISPATCHED) { controller.checkThermalHealth() }

                controller.setWatchdogEnabled(false)
                controller.setWatchdogEnabled(true)
                reading.complete(ThermalZonePolicy.Reading(90, "cpu", "thermal_zone0"))
                pending.await()

                assertEquals(listOf(ThermalLevel.NORMAL), updates)
                assertEquals(ThermalLevel.NORMAL, LauncherEventBus.health.value.thermalLevel)
                assertNull(ThermalWatchdogDiagnostics.latest)
            }
        }
    }

    private fun budget(
        levels: MutableList<ThermalLevel> = mutableListOf(),
        warnings: MutableList<Boolean> = mutableListOf(),
        reverse: Boolean = false,
        restore: () -> Unit = {}
    ) = HomeThermalBudgetController(
        renderStatus = { _, hot, _ -> warnings += hot },
        aplicarNivelesTermicos = { levels += it },
        calmarDecoraciones = {},
        restaurarPreferenciaMovimiento = restore,
        refrescarDecoracionesMusica = {},
        isReverseActive = { reverse },
        reduceMotionWhileDriving = { true }
    )
}
