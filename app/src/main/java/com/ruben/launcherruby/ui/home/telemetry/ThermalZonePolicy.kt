package com.ruben.launcherruby.ui.home.telemetry

internal object ThermalZonePolicy {

    data class Zone(
        val type: String?,
        val rawTemperature: String?
    )

    fun select(zones: Iterable<Zone>): Int? {
        var hottestRelevant: Int? = null
        var hottestGeneric: Int? = null

        zones.forEach { zone ->
            val temperature = parseTemperature(zone.rawTemperature) ?: return@forEach
            hottestGeneric = maxOf(hottestGeneric ?: temperature, temperature)
            if (isRelevant(zone.type)) {
                hottestRelevant = maxOf(hottestRelevant ?: temperature, temperature)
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
        return normalized.contains("cpu") || normalized.contains("soc") || normalized.contains("mtk")
    }
}
