package com.ruben.launcherruby.ui.home.telemetry

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import com.ruben.launcherruby.utils.McuState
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
                val controller = HomeHmiSafetyController(instrumentation.targetContext, { _, _, _ -> }, sample = {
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
                    { level, _, _ -> updates += level }, sample = { reading.await() })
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

    @Test fun performanceReadsCpuWithTheWatchdogDisabledWithoutThrottling() {
        instrumentation.runOnMainSync {
            runBlocking {
                val controller = HomeHmiSafetyController(instrumentation.targetContext, { _, _, _ -> }, sample = {
                    ThermalZonePolicy.Reading(85, "cpu", "thermal_zone0")
                })
                controller.setWatchdogEnabled(false)
                repeat(3) { controller.checkThermalHealth(showTemperature = true) }
                assertEquals(ThermalLevel.NORMAL, LauncherEventBus.health.value.thermalLevel)
                assertEquals(85, LauncherEventBus.health.value.thermalTempC)
            }
        }
    }

    @Test fun genericSensorKeepsItsTemperatureInHealthWithoutLabellingItCpu() {
        instrumentation.runOnMainSync {
            runBlocking {
                LauncherEventBus.updateThermal(ThermalLevel.NORMAL, null)
                val cpuReadings = mutableListOf<Boolean>()
                val controller = HomeHmiSafetyController(instrumentation.targetContext,
                    { _, _, cpu -> cpuReadings += cpu },
                    sample = { ThermalZonePolicy.Reading(85, "board", "thermal_zone0") })
                repeat(3) { controller.checkThermalHealth(showTemperature = true) }
                assertEquals(ThermalLevel.HOT, LauncherEventBus.health.value.thermalLevel)
                assertEquals(85, LauncherEventBus.health.value.thermalTempC)
                assertEquals(listOf(false, false, false), cpuReadings)
            }
        }
    }

    @Test fun powerCycleRequiresFreshReadingsForHeatingAndRecovery() {
        instrumentation.runOnMainSync {
            runBlocking {
                for ((initial, temp, target) in listOf(
                    Triple(ThermalLevel.NORMAL, 72, ThermalLevel.WARM),
                    Triple(ThermalLevel.HOT, 68, ThermalLevel.NORMAL)
                )) {
                    LauncherEventBus.updateThermal(initial, null)
                    var power = McuState(powerRevision = 1L)
                    val controller = HomeHmiSafetyController(instrumentation.targetContext,
                        { _, _, _ -> },
                        sample = { ThermalZonePolicy.Reading(temp, "cpu", "thermal_zone0") },
                        powerState = { power })
                    repeat(2) { controller.checkThermalHealth() }
                    // The sampler can also miss the entire sleep interval between two checks.
                    if (initial == ThermalLevel.HOT) {
                        power = power.copy(powerAwake = false, powerRevision = 2L)
                        controller.checkThermalHealth()
                        assertEquals(initial, LauncherEventBus.health.value.thermalLevel)
                    }

                    power = power.copy(powerAwake = true, powerRevision = 3L)
                    repeat(2) {
                        controller.checkThermalHealth()
                        assertEquals(initial, LauncherEventBus.health.value.thermalLevel)
                    }
                    controller.checkThermalHealth()
                    assertEquals(target, LauncherEventBus.health.value.thermalLevel)
                }
            }
        }
    }

    @Test fun pendingTemperatureFromBeforePowerCycleIsDiscarded() {
        instrumentation.runOnMainSync {
            runBlocking {
                LauncherEventBus.updateThermal(ThermalLevel.NORMAL, null)
                var power = McuState(powerRevision = 1L)
                val reading = CompletableDeferred<ThermalZonePolicy.Reading?>()
                val controller = HomeHmiSafetyController(instrumentation.targetContext,
                    { _, _, _ -> fail("Old power revision republished temperature") },
                    sample = { reading.await() }, powerState = { power })
                val pending = async(start = CoroutineStart.UNDISPATCHED) { controller.checkThermalHealth() }
                power = power.copy(powerRevision = 3L)
                reading.complete(ThermalZonePolicy.Reading(90, "cpu", "thermal_zone0"))
                pending.await()
                assertNull(LauncherEventBus.health.value.thermalTempC)
            }
        }
    }

    private fun budget(
        levels: MutableList<ThermalLevel> = mutableListOf(),
        warnings: MutableList<Boolean> = mutableListOf(),
        reverse: Boolean = false,
        restore: () -> Unit = {}
    ) = HomeThermalBudgetController(
        renderStatus = { _, hot, _, _ -> warnings += hot },
        aplicarNivelesTermicos = { levels += it },
        calmarDecoraciones = {},
        restaurarPreferenciaMovimiento = restore,
        refrescarDecoracionesMusica = {},
        isReverseActive = { reverse },
        reduceMotionWhileDriving = { true }
    )
}
