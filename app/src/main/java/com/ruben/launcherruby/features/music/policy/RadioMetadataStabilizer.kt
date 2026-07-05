package com.ruben.launcherruby.features.music.policy

/** Keeps RDS through transient blank reads, but never across a frequency change. */
class RadioMetadataStabilizer(private val unknownFrequency: Int = -1) {
    private var frequency = unknownFrequency
    private var stationName = ""

    fun resolve(nextFrequency: Int, nextStationName: String): String {
        if (nextFrequency == unknownFrequency) {
            reset()
            return ""
        }
        if (nextFrequency != frequency) {
            val changedFromKnownFrequency = frequency != unknownFrequency
            frequency = nextFrequency
            stationName = ""
            if (changedFromKnownFrequency) return ""
        }
        nextStationName.trim().takeIf { it.isNotEmpty() }?.let { stationName = it }
        return stationName
    }

    fun reset() {
        frequency = unknownFrequency
        stationName = ""
    }
}
