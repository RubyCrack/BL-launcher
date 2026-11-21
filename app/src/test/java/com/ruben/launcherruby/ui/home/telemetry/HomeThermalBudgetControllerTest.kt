package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThermalBudgetControllerTest {

    @Test
    fun stableThermalLevelOnlyUpdatesTemperatureUntilExplicitReapply() {
        val recorder = Recorder()
        val controller = recorder.controller()

        controller.onThermalUpdate(ThermalLevel.WARM, 70)
        controller.onThermalUpdate(ThermalLevel.WARM, 71)
        controller.onThermalUpdate(ThermalLevel.WARM, 71)

        assertEquals(listOf(70, 71), recorder.renderedTemperatures)
        assertEquals(listOf(ThermalLevel.WARM), recorder.appliedLevels)
        assertEquals(1, recorder.restoreCount)
        assertEquals(1, recorder.refreshCount)

        recorder.thermalLevel = ThermalLevel.WARM
        controller.reaplicar()
        assertEquals(listOf(ThermalLevel.WARM, ThermalLevel.WARM), recorder.appliedLevels)
        assertEquals(2, recorder.restoreCount)
    }

    @Test
    fun stableHotLevelDoesNotRepeatCalmingAndRecoveryStillRestoresMotion() {
        val recorder = Recorder()
        val controller = recorder.controller()

        controller.onThermalUpdate(ThermalLevel.HOT, 80)
        controller.onThermalUpdate(ThermalLevel.HOT, 81)
        controller.onThermalUpdate(ThermalLevel.NORMAL, 68)

        assertEquals(listOf(ThermalLevel.HOT, ThermalLevel.NORMAL), recorder.appliedLevels)
        assertEquals(1, recorder.calmCount)
        assertEquals(1, recorder.restoreCount)
    }

    @Test
    fun warmUpdateRendersAndRestoresDecorations() {
        val recorder = Recorder()
        val controller = recorder.controller()

        controller.onThermalUpdate(ThermalLevel.WARM, 82)

        assertEquals(listOf("CPU 82°C · 20 FPS"), recorder.renderedTexts)
        assertEquals(listOf(ThermalLevel.WARM), recorder.appliedLevels)
        assertEquals(1, recorder.restoreCount)
        assertEquals(1, recorder.refreshCount)
        assertEquals(0, recorder.calmCount)
    }

    @Test
    fun hotUpdateCalmsDecorationsWithoutRestoringThem() {
        val recorder = Recorder()
        val controller = recorder.controller()

        controller.onThermalUpdate(ThermalLevel.HOT, 88)

        assertEquals(listOf("THERMAL OVERHEAT"), recorder.renderedTexts)
        assertEquals(listOf(ThermalLevel.HOT), recorder.appliedLevels)
        assertEquals(1, recorder.calmCount)
        assertEquals(0, recorder.restoreCount)
        assertEquals(0, recorder.refreshCount)
    }

    @Test
    fun speedThresholdSuppressesAndThenRestoresMotion() {
        val recorder = Recorder(reduceMotion = true)
        val controller = recorder.controller()

        controller.onSpeedChanged(31)
        assertTrue(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.calmCount)

        controller.onSpeedChanged(30)
        assertFalse(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.restoreCount)
    }

    @Test
    fun repeatedTelemetryOnlyAppliesMotionOnSuppressionTransitions() {
        val recorder = Recorder(reduceMotion = true)
        val controller = recorder.controller()

        listOf(0, 0, 20, 30).forEach(controller::onSpeedChanged)
        assertEquals(1, recorder.restoreCount)
        listOf(31, 31, 50, 45).forEach(controller::onSpeedChanged)
        assertEquals(1, recorder.calmCount)
        listOf(30, 25, 0, 0).forEach(controller::onSpeedChanged)
        assertEquals(2, recorder.restoreCount)
    }

    @Test
    fun preferenceChangeAndExplicitReapplyStillRestoreMotion() {
        val recorder = Recorder(reduceMotion = true)
        val controller = recorder.controller()
        controller.onSpeedChanged(50)

        recorder.reduceMotion = false
        controller.onSpeedChanged(50)
        controller.onSpeedChanged(50)
        assertFalse(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.restoreCount)

        controller.reaplicar()
        assertEquals(2, recorder.restoreCount)
        assertEquals(1, recorder.refreshCount)
    }

    @Test
    fun freshGpsFallbackOnlyAppliesMotionWhenItsDecisionChanges() {
        val recorder = Recorder(reduceMotion = true, gps = GpsSpeedSnapshot(8_000L, 50))
        val controller = recorder.controller()
        repeat(5) { controller.onSpeedChanged(null) }
        assertEquals(1, recorder.calmCount)

        recorder.gps = GpsSpeedSnapshot(9_000L, 0)
        repeat(5) { controller.onSpeedChanged(null) }
        assertEquals(1, recorder.restoreCount)
    }

    @Test
    fun hotWarningTracksTemperatureEvenWhenItsTitleIsUnchanged() {
        val recorder = Recorder()
        val controller = recorder.controller()
        controller.onThermalUpdate(ThermalLevel.HOT, 88)
        controller.onThermalUpdate(ThermalLevel.HOT, 93)
        controller.onThermalUpdate(ThermalLevel.HOT, 93)
        controller.onThermalUpdate(ThermalLevel.HOT, null)

        assertEquals(listOf(88, 93, null), recorder.renderedTemperatures)
    }

    @Test
    fun validTelemetryZeroRepresentsStoppedEvenWhenGpsIsMoving() {
        val recorder = Recorder(
            reduceMotion = true,
            nowMs = 10_000L,
            gps = GpsSpeedSnapshot(lastFixAtMs = 8_000L, speedKmh = 50)
        )
        val controller = recorder.controller()

        controller.onSpeedChanged(0)

        assertFalse(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.restoreCount)
        assertEquals(0, recorder.calmCount)
    }

    @Test
    fun unknownTelemetryUsesFreshGpsButStaleGpsDoesNotChangeDecision() {
        val fresh = Recorder(
            reduceMotion = true,
            nowMs = 10_000L,
            gps = GpsSpeedSnapshot(lastFixAtMs = 8_000L, speedKmh = 50)
        )
        val freshController = fresh.controller()
        freshController.onSpeedChanged(null)
        assertTrue(freshController.motionSuppressedBySpeed)

        val stale = Recorder(
            reduceMotion = true,
            nowMs = 20_000L,
            gps = GpsSpeedSnapshot(lastFixAtMs = 8_000L, speedKmh = 50)
        )
        val staleController = stale.controller()
        staleController.onSpeedChanged(null)
        assertFalse(staleController.motionSuppressedBySpeed)
        assertEquals(0, stale.restoreCount)
        assertEquals(0, stale.calmCount)
    }

    @Test
    fun unknownTelemetryWithoutGpsPreservesPreviousSuppression() {
        val recorder = Recorder(reduceMotion = true, nowMs = 10_000L)
        val controller = recorder.controller()

        controller.onSpeedChanged(50)
        controller.onSpeedChanged(null)

        assertTrue(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.calmCount)
        assertEquals(0, recorder.restoreCount)
    }

    @Test
    fun reversePreventsThermalRecoveryFromRestoringDecorations() {
        val recorder = Recorder(reverse = true)

        recorder.controller().onThermalUpdate(ThermalLevel.NORMAL, 70)

        assertEquals(0, recorder.restoreCount)
        assertEquals(0, recorder.refreshCount)
    }

    @Test
    fun reapplyReadsTheLatestThermalLevel() {
        val recorder = Recorder(thermalLevel = ThermalLevel.HOT)
        val controller = recorder.controller()

        controller.reaplicar()

        assertEquals(ThermalLevel.HOT, controller.level)
        assertEquals(listOf(ThermalLevel.HOT), recorder.appliedLevels)
        assertEquals(1, recorder.calmCount)
    }

    @Test
    fun initialBudgetUpdatesLevelWithoutRestoringDecorations() {
        val recorder = Recorder(thermalLevel = ThermalLevel.WARM)
        val controller = recorder.controller()

        controller.reaplicarSinMovimiento()

        assertEquals(ThermalLevel.WARM, controller.level)
        assertEquals(listOf(ThermalLevel.WARM), recorder.appliedLevels)
        assertEquals(0, recorder.calmCount)
        assertEquals(0, recorder.restoreCount)
        assertEquals(0, recorder.refreshCount)
    }

    @Test
    fun initialHotBudgetStillCalmsDecorations() {
        val recorder = Recorder(thermalLevel = ThermalLevel.HOT)
        val controller = recorder.controller()

        controller.reaplicarSinMovimiento()

        assertEquals(ThermalLevel.HOT, controller.level)
        assertEquals(listOf(ThermalLevel.HOT), recorder.appliedLevels)
        assertEquals(1, recorder.calmCount)
        assertEquals(0, recorder.restoreCount)
        assertEquals(0, recorder.refreshCount)
    }

    @Test fun disablingDrivingReductionWithoutSpeedClearsSuppression() {
        val recorder = Recorder(reduceMotion = true)
        val controller = recorder.controller()
        controller.onSpeedChanged(50)
        recorder.reduceMotion = false
        controller.onSpeedChanged(null)
        assertFalse(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.restoreCount)
    }

    @Test fun resumeAfterPreferenceChangeClearsSuppressionWithoutAFreshFix() {
        val recorder = Recorder(reduceMotion = true)
        val controller = recorder.controller()
        controller.onSpeedChanged(50)
        recorder.reduceMotion = false
        controller.reaplicar()
        assertFalse(controller.motionSuppressedBySpeed)
        assertEquals(1, recorder.restoreCount)
    }

    private class Recorder(
        var thermalLevel: ThermalLevel = ThermalLevel.NORMAL,
        var reverse: Boolean = false,
        var reduceMotion: Boolean = false,
        var nowMs: Long = 10_000L,
        var gps: GpsSpeedSnapshot = GpsSpeedSnapshot(0L, 0)
    ) {
        val renderedTexts = mutableListOf<String>()
        val renderedTemperatures = mutableListOf<Int?>()
        val appliedLevels = mutableListOf<ThermalLevel>()
        var calmCount = 0
        var restoreCount = 0
        var refreshCount = 0

        fun controller() = HomeThermalBudgetController(
            renderStatus = { text, _, temp, _ ->
                renderedTexts += text
                renderedTemperatures += temp
            },
            aplicarNivelesTermicos = { appliedLevels += it },
            calmarDecoraciones = { calmCount++ },
            restaurarPreferenciaMovimiento = { restoreCount++ },
            refrescarDecoracionesMusica = { refreshCount++ },
            isReverseActive = { reverse },
            reduceMotionWhileDriving = { reduceMotion },
            currentThermalLevel = { thermalLevel },
            currentGpsSpeed = { gps },
            elapsedRealtimeMs = { nowMs }
        )
    }
}
