package com.ruben.launcherruby.features.weather

import android.content.Context
import android.location.Geocoder
import android.util.Log
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import java.util.Locale

/** Android Binder stays isolated; the optional web lookup uses only a recent nearby GPS fix. */
internal class AndroidWeatherGeocoder internal constructor(
    private val platformLookup: (Double, Double) -> String?,
    private val webLookup: suspend (Double, Double) -> String?,
    private val currentGps: () -> WeatherLocationPolicy.Coordinates?,
    private val elapsedNowMs: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val platformAvailable: () -> Boolean = { true },
    private val gpsRevision: StateFlow<Long>,
    private val platformTimeoutMs: Long = 3_000L
) {
    constructor(
        context: Context,
        gpsRevision: StateFlow<Long>,
        currentGps: () -> WeatherLocationPolicy.Coordinates?
    ) : this(
        platformLookup = platformLookup(context.applicationContext),
        webLookup = { latitude, longitude -> webGeocoder.resolve(latitude, longitude) },
        currentGps = currentGps,
        platformAvailable = Geocoder::isPresent,
        gpsRevision = gpsRevision
    )

    @Volatile private var platformCooldownUntilMs = 0L

    suspend fun resolve(latitude: Double, longitude: Double): WeatherCityResolver.City? {
        val target = WeatherLocationPolicy.Coordinates(latitude, longitude)
        if (!target.isValid()) return null
        val lookup = platformLookup
        val now = elapsedNowMs()
        if (now >= platformCooldownUntilMs) {
            val result = executor.run(timeoutMs = platformTimeoutMs) {
                runCatching {
                    val available = platformAvailable()
                    available to if (available) lookup(latitude, longitude) else null
                }
            }
            result?.exceptionOrNull()?.let { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Android geocoder failed: ${error.javaClass.simpleName}")
            }
            if (result == null || result.isFailure || result.getOrNull()?.first == false) {
                platformCooldownUntilMs = elapsedNowMs() + PLATFORM_TIMEOUT_COOLDOWN_MS
                if (result == null) Log.w(TAG, "Android geocoder timeout (>${platformTimeoutMs}ms)")
            }
            result?.getOrNull()?.second?.trim()?.takeIf { it.isNotEmpty() }?.let {
                return WeatherCityResolver.City(it)
            }
        }
        // A city from a different area must not enrich this weather reading.
        fun nearbyGps() = currentGps()?.takeIf {
            it.isValid() && !WeatherLocationPolicy.hasMovedBeyond(it, target, 1_000f)
        }
        val revision = gpsRevision.value
        val gps = nearbyGps() ?: return null
        if (gpsRevision.value != revision) return null
        val city = coroutineScope {
            val invalidated = async { gpsRevision.first { it != revision } }
            val lookup = async {
                if (gpsRevision.value == revision) webLookup(gps.latitude, gps.longitude) else null
            }
            try {
                select {
                    invalidated.onAwait { null }
                    lookup.onAwait { it }
                }
            } finally {
                invalidated.cancel()
                lookup.cancel()
            }
        }
        return city?.takeIf { nearbyGps() != null && gpsRevision.value == revision }
            ?.let { WeatherCityResolver.City(it, revision) }
    }

    private companion object {
        val executor = IsolatedBlockingCallExecutor("WeatherGeocoder")
        val webGeocoder by lazy { WeatherWebGeocoder() }
        const val TAG = "WeatherManager"
        const val PLATFORM_TIMEOUT_COOLDOWN_MS = 600_000L
        fun platformLookup(context: Context): (Double, Double) -> String? = { latitude, longitude ->
            @Suppress("DEPRECATION")
            val address = Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)?.firstOrNull()
            listOf(address?.locality, address?.subAdminArea, address?.adminArea)
                .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
        }
    }
}
