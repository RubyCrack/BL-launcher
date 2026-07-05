package com.ruben.launcherruby.hardware.canbus.policy

internal data class IcarSampleClassification(
    val hasAnyTelemetry: Boolean,
    val refreshesCanHealth: Boolean
)

internal fun classifyIcarSample(
    hasDriveData: Boolean,
    hasCanBodyData: Boolean,
    hasBatteryData: Boolean
): IcarSampleClassification {
    val hasCanData = hasDriveData || hasCanBodyData
    return IcarSampleClassification(
        hasAnyTelemetry = hasCanData || hasBatteryData,
        refreshesCanHealth = hasCanData
    )
}
