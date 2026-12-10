package com.ruben.launcherruby.features.weather

/** Resolves and caches a city using a coarse coordinate cell. */
internal class WeatherCityResolver(
    private val geocode: suspend (latitude: Double, longitude: Double) -> City?
) {
    data class City(val name: String, val gpsRevision: Long? = null)

    private data class CachedCity(val latitudeKey: Double, val longitudeKey: Double, val name: String)

    @Volatile private var cached: CachedCity? = null

    fun restore(latitude: Double, longitude: Double, city: String) {
        if (!WeatherLocationPolicy.Coordinates(latitude, longitude).isValid()) return
        val name = city.trim().takeIf { it.isNotEmpty() && it != "--" } ?: return
        cached = CachedCity(
            WeatherLocationPolicy.roundToCell(latitude),
            WeatherLocationPolicy.roundToCell(longitude),
            name
        )
    }

    /** Immediate lookup only; never geocodes or reuses a city from a different cell. */
    fun cachedCity(latitude: Double, longitude: Double): String? {
        if (!WeatherLocationPolicy.Coordinates(latitude, longitude).isValid()) return null
        val snapshot = cached ?: return null
        return snapshot.name.takeIf {
            WeatherLocationPolicy.roundToCell(latitude) == snapshot.latitudeKey &&
                WeatherLocationPolicy.roundToCell(longitude) == snapshot.longitudeKey
        }
    }

    suspend fun resolve(latitude: Double, longitude: Double): City? {
        if (!WeatherLocationPolicy.Coordinates(latitude, longitude).isValid()) return null
        cachedCity(latitude, longitude)?.let { return City(it) }
        val city = geocode(latitude, longitude) ?: return null
        val name = city.name.trim().takeIf { it.isNotEmpty() && it != "--" } ?: return null
        return city.copy(name = name)
    }
}
