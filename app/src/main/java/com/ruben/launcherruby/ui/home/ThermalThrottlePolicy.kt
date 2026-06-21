package com.ruben.launcherruby.ui.home

internal class ThermalThrottlePolicy(
    private val enableAtC: Int = 85,
    private val disableAtC: Int = 78,
    private val requiredReadings: Int = 3
) {
    enum class Decision { KEEP, ENABLE, DISABLE }

    private var hotReadings = 0
    private var coolReadings = 0

    fun evaluate(tempC: Int?, active: Boolean): Decision {
        if (tempC == null) {
            reset()
            return Decision.KEEP
        }

        return if (active) evaluateActive(tempC) else evaluateInactive(tempC)
    }

    private fun evaluateActive(tempC: Int): Decision {
        hotReadings = 0
        coolReadings = if (tempC <= disableAtC) coolReadings + 1 else 0
        return if (coolReadings >= requiredReadings) {
            reset()
            Decision.DISABLE
        } else {
            Decision.KEEP
        }
    }

    private fun evaluateInactive(tempC: Int): Decision {
        coolReadings = 0
        hotReadings = if (tempC >= enableAtC) hotReadings + 1 else 0
        return if (hotReadings >= requiredReadings) {
            reset()
            Decision.ENABLE
        } else {
            Decision.KEEP
        }
    }

    private fun reset() {
        hotReadings = 0
        coolReadings = 0
    }
}
