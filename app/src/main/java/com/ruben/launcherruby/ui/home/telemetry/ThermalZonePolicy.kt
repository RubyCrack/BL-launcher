package com.ruben.launcherruby.ui.home.telemetry

internal object ThermalZonePolicy {

    data class Zone(
        val type: String?,
        val rawTemperature: String?,
        val name: String? = null
    )

    data class Reading(val temperatureC: Int, val type: String?, val name: String?)

    fun select(zones: Iterable<Zone>): Int? = selectReading(zones)?.temperatureC

    fun selectReading(zones: Iterable<Zone>): Reading? {
        var hottestRelevant: Reading? = null
        var hottestGeneric: Reading? = null

        zones.forEach { zone ->
            val temperature = parseTemperature(zone.rawTemperature) ?: return@forEach
            val reading = Reading(temperature, zone.type, zone.name)
            if (temperature > (hottestGeneric?.temperatureC ?: -1)) hottestGeneric = reading
            if (isRelevant(zone.type)) {
                if (temperature > (hottestRelevant?.temperatureC ?: -1)) hottestRelevant = reading
            }
        }

        return hottestRelevant ?: hottestGeneric
    }

    private fun parseTemperature(rawTemperature: String?): Int? {
        val raw = rawTemperature?.trim()?.toLongOrNull() ?: return null
        return when {
            raw in 0L..150L -> raw.toInt()
            raw in 1_000L..150_000L -> (raw / 1_000L).toInt()
            else -> null
        }
    }

    private fun isRelevant(type: String?): Boolean {
        val normalized = type?.trim()?.lowercase().orEmpty()
        return normalized.contains("cpu") || normalized.contains("soc")
    }
}
