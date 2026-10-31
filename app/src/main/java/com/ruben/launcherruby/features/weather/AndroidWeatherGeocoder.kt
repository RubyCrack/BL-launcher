package com.ruben.launcherruby.features.weather

import android.content.Context
import android.location.Geocoder
import android.util.Log
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import kotlinx.coroutines.CancellationException
import java.util.Locale

/** Android Binder stays isolated; the optional web lookup uses only a recent nearby GPS fix. */
internal class AndroidWeatherGeocoder internal constructor(
    private val platformLookup: (Double, Double) -> String?,
    private val webLookup: suspend (Double, Double) -> String?,
    private val currentGps: () -> WeatherLocationPolicy.Coordinates?
) {
    constructor(context: Context, currentGps: () -> WeatherLocationPolicy.Coordinates?) : this(
        platformLookup = platformLookup(context.applicationContext),
        webLookup = WeatherWebGeocoder()::resolve,
        currentGps = currentGps
    )

    suspend fun resolve(latitude: Double, longitude: Double): String? {
        val target = WeatherLocationPolicy.Coordinates(latitude, longitude)
        if (!target.isValid()) return null
        val lookup = platformLookup
        val result = executor.run(timeoutMs = 3_000L) {
            runCatching { lookup(latitude, longitude) }
        }
        result?.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Android geocoder failed: ${error.javaClass.simpleName}")
        }
        if (result == null) Log.w(TAG, "Android geocoder timeout (>3s)")
        result?.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val gps = currentGps()?.takeIf { it.isValid() } ?: return null
        // A city from a different area must not enrich this weather reading.
        if (WeatherLocationPolicy.hasMovedBeyond(gps, target, 1_000f)) return null
        return webLookup(gps.latitude, gps.longitude)
    }

    private companion object {
        val executor = IsolatedBlockingCallExecutor("WeatherGeocoder")
        const val TAG = "WeatherManager"
        fun platformLookup(context: Context): (Double, Double) -> String? = { latitude, longitude ->
            if (!Geocoder.isPresent()) {
                Log.i(TAG, "Android geocoder unavailable")
                null
            } else {
                @Suppress("DEPRECATION")
                val address = Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)?.firstOrNull()
                address?.locality ?: address?.subAdminArea ?: address?.adminArea
            }
        }
    }
}
