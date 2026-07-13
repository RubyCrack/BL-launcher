package com.ruben.launcherruby.ui.main.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.util.Log

/** LocationManager adapter. Callback is cleared before unregistering to avoid Activity retention. */
internal class AndroidSpeedLocationSource(context: Context) : SpeedLocationSource, LocationListener {
    private val locationManager =
        context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var onSpeedMetersPerSecond: ((Float) -> Unit)? = null

    @SuppressLint("MissingPermission")
    override fun start(
        intervalMs: Long,
        minDistanceMeters: Float,
        onSpeedMetersPerSecond: (Float) -> Unit
    ) {
        stop()
        this.onSpeedMetersPerSecond = onSpeedMetersPerSecond
        try {
            val provider = when {
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
                    LocationManager.GPS_PROVIDER
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ->
                    LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider == null) {
                this.onSpeedMetersPerSecond = null
                return
            }
            locationManager.requestLocationUpdates(
                provider,
                intervalMs,
                minDistanceMeters,
                this
            )
        } catch (exception: RuntimeException) {
            this.onSpeedMetersPerSecond = null
            Log.w(TAG, "Unable to start speed location updates", exception)
        }
    }

    override fun stop() {
        onSpeedMetersPerSecond = null
        try {
            locationManager.removeUpdates(this)
        } catch (exception: RuntimeException) {
            Log.w(TAG, "Unable to stop speed location updates", exception)
        }
    }

    override fun onLocationChanged(location: Location) {
        onSpeedMetersPerSecond?.invoke(location.speed)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    private companion object {
        const val TAG = "MainSpeedLocation"
    }
}
