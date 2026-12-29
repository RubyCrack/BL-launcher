package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel

internal class ThermalThrottlePolicy(
    private val warmAtC: Int = 70,
    private val hotAtC: Int = 75,
    private val recoverAtC: Int = 68,
    private val requiredReadings: Int = 3
) {
    private var warmReadings = 0
    private var hotReadings = 0
    private var coolReadings = 0

    fun evaluate(tempC: Int?, currentLevel: ThermalLevel): ThermalLevel {
        if (tempC == null) {
            reset()
            return currentLevel
        }

        // A hot sample also counts toward WARM. Entering WARM must preserve the hot streak.
        warmReadings = if (currentLevel == ThermalLevel.NORMAL && tempC >= warmAtC) warmReadings + 1 else 0
        hotReadings = if (currentLevel != ThermalLevel.HOT && tempC >= hotAtC) hotReadings + 1 else 0
        coolReadings = if (currentLevel != ThermalLevel.NORMAL && tempC <= recoverAtC) coolReadings + 1 else 0
        return when {
            hotReadings >= requiredReadings -> ThermalLevel.HOT
            warmReadings >= requiredReadings -> ThermalLevel.WARM
            coolReadings >= requiredReadings -> ThermalLevel.NORMAL
            else -> currentLevel
        }
    }

    fun reset() {
        warmReadings = 0
        hotReadings = 0
        coolReadings = 0
    }
}
