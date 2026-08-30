package com.ruben.launcherruby.core.diagnostics.performance

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfProbeSettingsMonitorContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt"
    ).readText()

    @Test
    fun settingsMonitorReusesTheSingleFrameMetricsListener() {
        assertEquals(1, "addOnFrameMetricsAvailableListener(".countIn(source))
        assertTrue(source.contains("fun startSettingsResourceMonitoring("))
        assertTrue(source.contains("fun stopSettingsResourceMonitoring()"))
        assertTrue(source.contains("fun settingsResourceFrameStats()"))
        assertTrue(source.contains("val settingsResourceActive = settingsFrameLoadMonitor.isActive"))
        assertTrue(source.contains("settingsResourceActive = settingsResourceActive"))
        assertTrue(source.contains("if (settingsResourceActive)"))
        assertTrue(source.contains("settingsFrameLoadMonitor.record("))
    }

    private fun String.countIn(value: String): Int = Regex(Regex.escape(this)).findAll(value).count()
}
