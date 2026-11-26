package com.ruben.launcherruby.core.updater

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import kotlinx.coroutines.awaitCancellation

internal object OtaStationaryGps {
    @SuppressLint("MissingPermission")
    suspend fun track(context: Context, revision: Long = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerRevision) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val session = DrivingActionSignals.beginOtaGps(revision)
        val listener = SpeedListener(session)
        try {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1_000L, 0f, listener, Looper.getMainLooper()
            )
            awaitCancellation()
        } catch (_: SecurityException) {
            // The permission can be revoked between checking it and registering.
        } catch (_: IllegalArgumentException) {
            // The device does not expose a GPS provider.
        } finally {
            listener.active = false
            DrivingActionSignals.endOtaGps(session)
            runCatching { manager.removeUpdates(listener) }
        }
    }

    private class SpeedListener(private val session: Any) : LocationListenerCompat {
        var active = true

        override fun onProviderDisabled(provider: String) {
            if (active) DrivingActionSignals.invalidateOtaGpsStop(session)
        }

        override fun onLocationChanged(location: Location) {
            if (active) {
                DrivingActionSignals.updateOtaGps(session, location)
            }
        }
    }
}
