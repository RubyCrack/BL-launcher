package com.ruben.launcherruby.hardware.obd

import kotlin.math.abs

/**
 * Estimates the engaged gear from RPM and road speed using the measured C4 II 5-speed HDi ratios.
 * Requires two consecutive agreeing samples to avoid flicker during shifts and clutch transitions.
 */
internal class ObdGearEstimator {
    private var confirmedGear: String? = null
    private var pendingGear: String? = null
    private var pendingCount = 0
    private var invalidCount = 0

    fun estimate(rpm: Int?, speedKmh: Int?): String? {
        if (rpm == null || rpm < MIN_RUNNING_RPM || speedKmh == null || speedKmh < MIN_GEAR_SPEED_KMH) {
            reset()
            return null
        }
        val ratio = rpm.toFloat() / speedKmh
        val matched = GEAR_BANDS.firstOrNull { band ->
            abs(ratio - band.ratio) <= band.ratio * band.tolerance
        }?.label

        if (matched == null) {
            pendingGear = null
            pendingCount = 0
            invalidCount++
            if (invalidCount >= CONFIRM_SAMPLES) {
                confirmedGear = null
            }
            return confirmedGear
        }

        invalidCount = 0
        if (matched == confirmedGear) {
            pendingGear = null
            pendingCount = 0
            return confirmedGear
        }
        if (matched == pendingGear) {
            pendingCount++
        } else {
            pendingGear = matched
            pendingCount = 1
        }
        if (pendingCount >= CONFIRM_SAMPLES) {
            confirmedGear = matched
            pendingGear = null
            pendingCount = 0
        }
        return confirmedGear
    }

    fun reset() {
        confirmedGear = null
        pendingGear = null
        pendingCount = 0
        invalidCount = 0
    }

    private data class GearBand(val label: String, val ratio: Float, val tolerance: Float)

    private companion object {
        const val MIN_RUNNING_RPM = 400
        const val MIN_GEAR_SPEED_KMH = 4
        const val CONFIRM_SAMPLES = 2

        // Calibrated from Dec 21, 2026 C4 II HDi drive logs (3,831 paired RPM/speed samples).
        val GEAR_BANDS = listOf(
            GearBand("1", 112f, 0.12f),
            GearBand("2", 60f, 0.12f),
            GearBand("3", 37f, 0.10f),
            GearBand("4", 26f, 0.09f),
            GearBand("5", 21f, 0.09f)
        )
    }
}
