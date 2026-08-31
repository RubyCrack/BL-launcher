package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.performance.SectionStats

internal data class SettingsResourceSnapshot(
    val totalRamBytes: Long?,
    val availableRamBytes: Long?,
    val launcherPssKb: Long?,
    val javaHeapUsedBytes: Long?,
    val javaHeapMaxBytes: Long?,
    val processCpuPercent: Double?,
    val frameStats: SectionStats?,
    val externalApps: SettingsExternalAppMemorySnapshot = SettingsExternalAppMemorySnapshot(
        status = SettingsExternalAppMemoryStatus.UNAVAILABLE,
        apps = emptyList()
    )
)

internal data class SettingsResourceText(
    val systemRam: String,
    val launcherMemory: String,
    val launcherCpu: String,
    val renderLoad: String,
    val externalApps: String
)
