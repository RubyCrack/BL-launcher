package com.ruben.launcherruby.features.weather

/** Resolves and caches a city using a coarse coordinate cell. */
internal class WeatherCityResolver(
    private val geocode: suspend (latitude: Double, longitude: Double) -> String?
) {
    private data class CachedCity(val latitudeKey: Double, val longitudeKey: Double, val name: String)

    @Volatile private var cached: CachedCity? = null

    fun restore(latitude: Double, longitude: Double, city: String) {
        if (!WeatherLocationPolicy.Coordinates(latitude, longitude).isValid()) return
        val name = city.trim().takeIf { it.isNotEmpty() && it != "--" } ?: return
        cached = CachedCity(roundToCell(latitude), roundToCell(longitude), name)
    }

    /** Immediate lookup only; never geocodes or reuses a city from a different cell. */
    fun cachedCity(latitude: Double, longitude: Double): String? {
        if (!WeatherLocationPolicy.Coordinates(latitude, longitude).isValid()) return null
        val snapshot = cached ?: return null
        return snapshot.name.takeIf {
            roundToCell(latitude) == snapshot.latitudeKey &&
                roundToCell(longitude) == snapshot.longitudeKey
        }
    }

    suspend fun resolve(latitude: Double, longitude: Double): String {
        if (!WeatherLocationPolicy.Coordinates(latitude, longitude).isValid()) return "--"
        cachedCity(latitude, longitude)?.let { return it }
        val resolved = geocode(latitude, longitude)
        resolved?.let { restore(latitude, longitude, it) }
        return cachedCity(latitude, longitude) ?: "--"
    }

    private fun roundToCell(value: Double): Double = Math.round(value * 100.0) / 100.0
}
