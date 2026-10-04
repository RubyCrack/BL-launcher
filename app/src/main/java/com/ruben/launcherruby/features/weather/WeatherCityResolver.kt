package com.ruben.launcherruby.features.weather

/** Resolves and caches a city using a coarse coordinate cell. */
internal class WeatherCityResolver(
    private val geocode: suspend (latitude: Double, longitude: Double) -> String?
) {
    private var cachedCityName: String? = null
    private var cachedLatitudeKey = Double.NaN
    private var cachedLongitudeKey = Double.NaN

    /** Immediate lookup only; never geocodes or reuses a city from a different cell. */
    fun cachedCity(latitude: Double, longitude: Double): String? {
        val latitudeKey = roundToCell(latitude)
        val longitudeKey = roundToCell(longitude)
        val cached = cachedCityName
        if (
            cached != null &&
            latitudeKey == cachedLatitudeKey &&
            longitudeKey == cachedLongitudeKey
        ) {
            return cached
        }

        return null
    }

    suspend fun resolve(latitude: Double, longitude: Double): String {
        cachedCity(latitude, longitude)?.let { return it }
        val resolved = geocode(latitude, longitude)
        if (resolved != null) {
            cachedCityName = resolved
            cachedLatitudeKey = roundToCell(latitude)
            cachedLongitudeKey = roundToCell(longitude)
            return resolved
        }

        return "--"
    }

    private fun roundToCell(value: Double): Double = Math.round(value * 100.0) / 100.0
}
