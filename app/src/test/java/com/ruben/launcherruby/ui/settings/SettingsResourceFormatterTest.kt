package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.performance.SectionStats
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsResourceFormatterTest {

    @Test
    fun completeSnapshotFormatsFourCompactRows() {
        val text = SettingsResourceFormatter.format(completeSnapshot(), Locale.forLanguageTag("es-ES"))

        assertEquals("1,3/2,0 GB · 700 MB libres", text.systemRam)
        assertEquals("PSS 182 MB · heap 74/256 MB", text.launcherMemory)
        assertEquals("8 %", text.launcherCpu)
        assertEquals("GPU~ 2,1 ms · 3 % lento", text.renderLoad)
    }

    @Test
    fun firstCpuSampleAndMissingFramesExposeHonestWarmupStates() {
        val text = SettingsResourceFormatter.format(
            completeSnapshot().copy(processCpuPercent = null, frameStats = null),
            Locale.US
        )

        assertEquals("CALENTANDO", text.launcherCpu)
        assertEquals("SIN MUESTRAS", text.renderLoad)
    }

    @Test
    fun unavailableMemorySourcesDoNotHideAvailableMetrics() {
        val text = SettingsResourceFormatter.format(
            completeSnapshot().copy(
                totalRamBytes = null,
                availableRamBytes = null,
                launcherPssKb = null
            ),
            Locale.US
        )

        assertEquals("--", text.systemRam)
        assertEquals("PSS -- · heap 74/256 MB", text.launcherMemory)
        assertEquals("8 %", text.launcherCpu)
    }

    @Test
    fun missingGpuDoesNotHideSlowFramesOrShowNaN() {
        val snapshot = completeSnapshot()
        val text = SettingsResourceFormatter.format(
            snapshot.copy(frameStats = snapshot.frameStats!!.copy(avgGpuMs = Double.NaN)), Locale.US
        )
        assertEquals("GPU~ -- · 3 % lento", text.renderLoad)
    }

    @Test
    fun zeroFrameSnapshotIsReportedAsMissingSamples() {
        val text = SettingsResourceFormatter.format(
            completeSnapshot().copy(frameStats = completeSnapshot().frameStats!!.copy(frameCount = 0L)),
            Locale.US
        )

        assertEquals("SIN MUESTRAS", text.renderLoad)
    }

    @Test
    fun visibleAppsFormatAsCompactLinesWithPartialStatus() {
        val external = SettingsExternalAppMemorySnapshot(
            SettingsExternalAppMemoryStatus.PARTIAL,
            listOf(
                SettingsExternalAppMemoryEntry("spotify", "Spotify", 214L * 1_024L),
                SettingsExternalAppMemoryEntry("maps", "Google Maps", 176L * 1_024L),
                SettingsExternalAppMemoryEntry("radio", "Radio", 128L * 1_024L),
                SettingsExternalAppMemoryEntry("music", "Music", 96L * 1_024L)
            )
        )

        val text = SettingsResourceFormatter.format(completeSnapshot().copy(externalApps = external), Locale.US)

        assertEquals(
            "Spotify · 214 MB\nGoogle Maps · 176 MB\nRadio · 128 MB\nDATOS PARCIALES",
            text.externalApps
        )
    }

    @Test
    fun noVisibleExternalAppsExplainTheEmptyDiagnostic() {
        val external = SettingsExternalAppMemorySnapshot(
            SettingsExternalAppMemoryStatus.NO_VISIBLE_PROCESSES,
            emptyList()
        )

        val text = SettingsResourceFormatter.format(completeSnapshot().copy(externalApps = external), Locale.US)

        assertEquals("SIN PROCESOS VISIBLES", text.externalApps)
    }

    @Test
    fun unavailableExternalAppsExplainTheUnavailableDiagnostic() {
        val external = SettingsExternalAppMemorySnapshot(
            SettingsExternalAppMemoryStatus.UNAVAILABLE,
            emptyList()
        )

        val text = SettingsResourceFormatter.format(completeSnapshot().copy(externalApps = external), Locale.US)

        assertEquals("NO DISPONIBLE", text.externalApps)
    }

    private fun completeSnapshot() = SettingsResourceSnapshot(
        totalRamBytes = 2_048L * MIB,
        availableRamBytes = 700L * MIB,
        launcherPssKb = 182L * 1_024L,
        javaHeapUsedBytes = 74L * MIB,
        javaHeapMaxBytes = 256L * MIB,
        processCpuPercent = 8.0,
        frameStats = SectionStats(
            section = "settings_resources",
            frameCount = 100L,
            jankFrames = 3L,
            jankPercent = 3.0,
            droppedFrames = 3L,
            p50Ms = 10.0,
            p90Ms = 15.0,
            p99Ms = 20.0,
            worstMs = 25.0,
            avgGpuMs = 2.1
        )
    )

    private companion object {
        private const val MIB = 1_024L * 1_024L
    }
}
