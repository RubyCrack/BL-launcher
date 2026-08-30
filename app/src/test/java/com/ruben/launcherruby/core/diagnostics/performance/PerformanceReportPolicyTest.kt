package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceReportPolicyTest {

    @Test fun thirtyHertzUsesThirtyThreeMillisecondBudget() {
        assertEquals(33_333_333L, PerformanceReportPolicy.frameBudgetNanos(30f))
    }

    @Test fun sixtyHertzUsesSixteenMillisecondBudget() {
        assertEquals(16_666_667L, PerformanceReportPolicy.frameBudgetNanos(60f))
    }

    @Test fun invalidRefreshRateFallsBackToSixtyHertz() {
        assertEquals(16_666_667L, PerformanceReportPolicy.frameBudgetNanos(0f))
    }

    @Test fun sessionsBelowOneMinuteAreTooShort() {
        assertTrue(PerformanceReportPolicy.isTooShort(59_999L))
        assertFalse(PerformanceReportPolicy.isTooShort(60_000L))
    }

    @Test fun frameMetricsSoloSeProcesanDuranteUnaSesionActiva() {
        assertFalse(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = false,
            startupMapActive = false
        ))
        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = true,
            fpsActive = false,
            startupMapActive = false
        ))
        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = true,
            startupMapActive = false
        ))
    }

    @Test fun startupMapTraceCapturesFramesWithoutManualSession() {
        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = false,
            startupMapActive = true
        ))
    }

    @Test fun startupStageCaptureKeepsFrameListenerActiveWithoutManualSession() {
        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = false,
            startupMapActive = false,
            startupStageActive = true
        ))
    }

    @Test fun settingsResourceMonitorKeepsFrameListenerActiveWithoutExportSession() {
        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = false,
            startupMapActive = false,
            settingsResourceActive = true
        ))
    }

    @Test fun manualAndMapCaptureRemainActiveAfterStartupStageCaptureStops() {
        val startupState = StartupFrameCaptureState()
        startupState.requestStop()
        startupState.recordFrame(isHomeFrame = true) { 10_000_000L }
        assertFalse(startupState.snapshot().active)

        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = true,
            fpsActive = false,
            startupMapActive = false,
            startupStageActive = false
        ))
        assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = false,
            startupMapActive = true,
            startupStageActive = false
        ))
    }
}
