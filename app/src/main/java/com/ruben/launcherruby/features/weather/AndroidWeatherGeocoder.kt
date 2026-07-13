package com.ruben.launcherruby.features.weather

import android.content.Context
import android.location.Geocoder
import android.util.Log
import kotlinx.coroutines.CancellationException
import java.util.Locale

/** Android adapter kept outside WeatherManager so Binder details stay isolated. */
internal class AndroidWeatherGeocoder(context: Context) {
    private val appContext = context.applicationContext

    suspend fun resolve(latitude: Double, longitude: Double): String? =
        try {
            WeatherGeocoderDispatcher.run(timeoutMs = GEOCODER_TIMEOUT_MS) {
                val geocoder = Geocoder(appContext, Locale.getDefault())
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(latitude, longitude, 1)
                addresses?.firstOrNull()?.let { address ->
                    address.locality ?: address.subAdminArea ?: address.adminArea
                }
            } ?: run {
                Log.w(TAG, "Geocoder timeout (>3s); keeping last city")
                null
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e(TAG, "Geocoder failed: ${exception.message}")
            null
        }

    private companion object {
        const val TAG = "WeatherManager"
        const val GEOCODER_TIMEOUT_MS = 3_000L
    }
}
