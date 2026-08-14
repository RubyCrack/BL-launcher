package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel

internal class ThermalThrottlePolicy(
    private val warmAtC: Int = 70,
    private val hotAtC: Int = 75,
    private val recoverAtC: Int = 68,
    private val requiredReadings: Int = 3
) {
    private var pendingTarget: ThermalLevel? = null
    private var pendingReadings = 0

    fun evaluate(tempC: Int?, currentLevel: ThermalLevel): ThermalLevel {
        val target = tempC?.let { transitionTarget(it, currentLevel) }
        if (target == null) {
            reset()
            return currentLevel
        }

        if (pendingTarget == target) {
            pendingReadings++
        } else {
            pendingTarget = target
            pendingReadings = 1
        }

        if (pendingReadings < requiredReadings) return currentLevel
        reset()
        return target
    }

    private fun transitionTarget(tempC: Int, currentLevel: ThermalLevel): ThermalLevel? =
        when (currentLevel) {
            ThermalLevel.NORMAL -> when {
                tempC >= hotAtC -> ThermalLevel.HOT
                tempC >= warmAtC -> ThermalLevel.WARM
                else -> null
            }
            ThermalLevel.WARM -> when {
                tempC >= hotAtC -> ThermalLevel.HOT
                tempC <= recoverAtC -> ThermalLevel.NORMAL
                else -> null
            }
            ThermalLevel.HOT -> if (tempC <= recoverAtC) ThermalLevel.NORMAL else null
        }

    private fun reset() {
        pendingTarget = null
        pendingReadings = 0
    }
}
