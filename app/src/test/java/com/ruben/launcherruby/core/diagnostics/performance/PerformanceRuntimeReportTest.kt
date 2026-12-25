package com.ruben.launcherruby.core.diagnostics.performance

import android.app.Application
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsSnapshot
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkSnapshot
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PerformanceRuntimeReportTest {
    @Test fun baseApkDigestMatchesFixture() {
        val apk = File.createTempFile("performance-digest", ".apk")
        try {
            apk.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", PerformanceRuntimeReport.baseApkSha256(apk))
        } finally {
            apk.delete()
        }
    }

    @Test fun fullSummaryKeepsEarlyPeakAndPreviewKeepsDiagnosticFields() {
        val summary = PerformanceRuntimeReport.Summary()
        val early = sample(0, 900, 100, 30)
        val late = sample(5_000, 300, 20, 31)
        summary.add(early)
        summary.add(late)
        assertTrue(summary.reportLine()!!.contains("nativePeakKb=900"))
        assertTrue(summary.reportLine()!!.contains("gcSinceStart=2"))
        val report = StringBuilder()
        PerformanceRuntimeReport.appendRetainedPreview(report, listOf(early, late), 1, 0, 5_000L)
        val text = report.toString()
        assertTrue(text.contains("pssDeltaKb="))
        assertTrue(text.contains("gcSinceStart="))
        assertTrue(text.contains("thermalLevels="))
        assertTrue(text.contains("thermal=30..31C"))
        assertTrue(text.contains("t(ms) javaU"))
        assertTrue(text.contains("section=dashboard_freeform"))
        assertTrue(text.contains("RUNTIME CONTEXT / THERMAL WATCHDOG"))
        assertTrue(text.contains("watchdogAgeMs=120"))
        assertFalse(text.contains("watchdogReadingAgeMs="))
    }

    @Test fun buildUsesFrozenSnapshotThermalLevelAndLocaleUsDecimals() {
        val prevLocale = Locale.getDefault()
        val prevHealth = LauncherEventBus.health.value
        Locale.setDefault(Locale.forLanguageTag("es-ES"))
        LauncherEventBus.updateThermal(ThermalLevel.HOT, 90)
        try {
            val snap = PerformanceRuntimeReport.Snapshot(
                sessionId = "s1",
                canFile = null,
                hwAccel = true,
                recordingContext = null,
                startupTimeline = StartupTimeline().snapshot(),
                startupMapTrace = StartupMapTrace().snapshot(),
                marks = listOf(PerformanceRuntimeReport.Mark("m1", 1_500_000L, 0, 0, 0, 0)),
                samples = emptyList(),
                dropped = 0,
                cpuBase = 0L,
                decodes = emptyList(),
                lifeFrames = PerformanceFrameDiagnostics.Counts(),
                durationMs = 1_000L,
                refreshRateHz = 60f,
                frameBudgetNanos = 16_666_666L,
                frameDiagnostics = PerformanceFrameDiagnostics(16_666_666L, 0L).finish(),
                thermalLevel = ThermalLevel.WARM
            )
            val built = PerformanceRuntimeReport.build(
                RuntimeEnvironment.getApplication(),
                snap,
                null,
                null,
                5_000L
            )
            assertTrue(built.contains("thermalRenderLevel=WARM"))
            assertTrue(built.contains("decorativeFrameIntervalMs=50"))
            assertTrue(built.contains("+      0.0 ms"))
            assertTrue(built.contains("worst=0.0ms"))
            assertTrue(built.contains("baseApkSha256="))
            assertTrue(built.contains("firmwareFingerprint="))
        } finally {
            Locale.setDefault(prevLocale)
            LauncherEventBus.updateThermal(prevHealth.thermalLevel, prevHealth.thermalTempC)
        }
    }

    private fun sample(elapsed: Long, native: Long, pss: Long, temperature: Int) = PerformanceRuntimeReport.Sample(
        elapsed, 100, 200, native, pss, 2, elapsed / 10, "Home", "n/a/${temperature}C", "NONE",
        "off", "dashboard_freeform", true, ThermalWatchdogDiagnostics.Reading(temperature, "cpu", 10L), 120L,
        PerformanceRuntimeReport.Sensors(temperature, "thermal_zone0:cpu", "thermal_zone0:cpu:${temperature}C"),
        DiagnosticGraphicsSnapshot("configured=x", "applied=x", "runtime=x"),
        MapWorkSnapshot(1, true, true, true, true, false, false, elapsed, List(10) { 0L }), "PERF_CPU none"
    )
}
