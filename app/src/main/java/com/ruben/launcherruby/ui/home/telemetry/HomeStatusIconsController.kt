package com.ruben.launcherruby.ui.home.telemetry

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.location.LocationManager
import android.os.SystemClock
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GpsFixAdmissionGate
import com.ruben.launcherruby.features.maps.location.GpsIndicatorPolicy
import com.ruben.launcherruby.features.maps.location.GpsIndicatorState
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeStatusIconsState(
    val gpsColor: Int?,
    val bluetooth: BluetoothConnectionState,
    val wifiConnected: Boolean = false,
    val gpsEnabled: Boolean = false
)

/** Owns Home connectivity views and admits at most one blocking service sample at a time. */
internal class HomeStatusIconsController(
    private val context: Context,
    private val prefs: SharedPreferences,
    lifecycleOwner: LifecycleOwner,
    private val isActivityDestroyed: () -> Boolean,
    private val gpsQuality: () -> GnssFixQuality?
) {
    private var lifecycleOwner: LifecycleOwner? = lifecycleOwner
    private var iconGps: ImageView? = null
    private var iconBluetooth: ImageView? = null
    private var onStatusIconsSampled: ((HomeStatusIconsState) -> Unit)? = null
    private var lastStatusIconUpdate = 0L
    @Volatile private var statusIconGeneration = 0L
    private var statusIconJob: Job? = null
    private var statusIconRefreshPending = false
    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) = invalidate()
    }

    init {
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
    }

    fun bindIcons(gps: ImageView?, bluetooth: ImageView?, renderStatus: ((HomeStatusIconsState) -> Unit)? = null) {
        invalidate()
        iconGps = gps
        iconBluetooth = bluetooth
        onStatusIconsSampled = renderStatus
        updateStatusIcons()
    }

    fun detach() {
        invalidate()
        lifecycleOwner?.lifecycle?.removeObserver(lifecycleObserver)
        lifecycleOwner = null
        iconGps = null
        iconBluetooth = null
        onStatusIconsSampled = null
        statusIconJob?.cancel()
        statusIconJob = null
    }

    fun updateStatusIcons() {
        if (!canUpdateStatusIcons()) return
        statusIconGeneration++
        statusIconRefreshPending = true
        if (statusIconJob?.isActive == true) return
        statusIconJob = checkNotNull(lifecycleOwner).lifecycleScope.launch {
            try {
                while (statusIconRefreshPending && canUpdateStatusIcons()) {
                    statusIconRefreshPending = false
                    val generation = statusIconGeneration
                    val needsGps = iconGps != null
                    val needsCruise = onStatusIconsSampled != null
                    val needsBluetooth = iconBluetooth != null || needsCruise
                    val quality = gpsQuality()
                    val state = withContext(DispatcherProvider.telemetry) {
                        if (generation != statusIconGeneration) return@withContext null
                        val permitted = needsGps && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                            PackageManager.PERMISSION_GRANTED
                        if (generation != statusIconGeneration) return@withContext null
                        val providerEnabled = (needsCruise || permitted) && runCatching {
                            (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
                                ?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
                        }.getOrDefault(false)
                        val gpsColor = if (needsGps) resolveGpsColor(providerEnabled && permitted, quality) else null
                        if (generation != statusIconGeneration) return@withContext null
                        val bluetooth = if (needsBluetooth) BluetoothConnectionResolver.sample(context)
                            else BluetoothConnectionState.UNKNOWN
                        if (generation != statusIconGeneration) return@withContext null
                        val wifi = needsCruise && runCatching {
                            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                            @Suppress("DEPRECATION")
                            manager?.activeNetworkInfo?.let { it.isConnected && it.type == android.net.ConnectivityManager.TYPE_WIFI } == true
                        }.getOrDefault(false)
                        HomeStatusIconsState(gpsColor, bluetooth, wifi, needsCruise && providerEnabled)
                    }
                    if (state != null && generation == statusIconGeneration && canUpdateStatusIcons()) {
                        state.gpsColor?.let { iconGps?.imageTintList = ColorStateList.valueOf(it) }
                        iconBluetooth?.imageTintList = ColorStateList.valueOf(
                            if (state.bluetooth == BluetoothConnectionState.CONNECTED) BLUETOOTH_CONNECTED_COLOR else STATUS_DISABLED_COLOR)
                        onStatusIconsSampled?.invoke(state)
                    }
                }
            } finally {
                statusIconJob = null
            }
        }
    }

    private fun canUpdateStatusIcons(): Boolean = !isActivityDestroyed() &&
        lifecycleOwner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true &&
        (iconGps != null || iconBluetooth != null || onStatusIconsSampled != null)

    fun invalidate() {
        statusIconGeneration++
        statusIconRefreshPending = false
        lastStatusIconUpdate = 0L
        // Let blocking Binder calls finish before admitting another sample.
    }

    fun updateStatusIconsIfNeeded() {
        if (!canUpdateStatusIcons()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusIconUpdate < STATUS_ICONS_REFRESH_MS) return
        lastStatusIconUpdate = now
        updateStatusIcons()
    }

    private fun resolveGpsColor(providerEnabled: Boolean, quality: GnssFixQuality?): Int {
        val gpsEnabledByUser = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        val lastFixAtMs = LauncherEventBus.health.value.lastGpsFixAtMs
        return when (GpsIndicatorPolicy.resolve(
            enabledByUser = gpsEnabledByUser,
            providerEnabled = providerEnabled,
            lastFixAtMs = lastFixAtMs,
            nowMs = SystemClock.elapsedRealtime(),
            recentWindowMs = GpsFixAdmissionGate.MAX_FIX_AGE_MS,
            quality = quality
        )) {
            GpsIndicatorState.DISABLED -> STATUS_DISABLED_COLOR
            GpsIndicatorState.WAITING -> GPS_WAITING_FIX_COLOR
            GpsIndicatorState.WEAK -> GPS_WEAK_COLOR
            GpsIndicatorState.LOCKED -> GPS_RECENT_FIX_COLOR
        }
    }

    private companion object {
        const val STATUS_ICONS_REFRESH_MS = 3_000L
        val STATUS_DISABLED_COLOR = "#555555".toColorInt()
        val BLUETOOTH_CONNECTED_COLOR = "#2196F3".toColorInt()
        val GPS_RECENT_FIX_COLOR = "#4CAF50".toColorInt()
        val GPS_WEAK_COLOR = "#FF9800".toColorInt()
        val GPS_WAITING_FIX_COLOR = "#FFC107".toColorInt()
    }
}
