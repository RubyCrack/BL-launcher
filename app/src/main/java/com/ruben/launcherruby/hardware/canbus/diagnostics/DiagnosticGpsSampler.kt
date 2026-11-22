package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import java.util.Locale

/**
 * Location samples belong to the diagnostic session, not to Home or the map camera.
 * No coordinates are written. Registration and removal run on a dedicated worker looper.
 */
internal class DiagnosticGpsSampler(
    private val isSessionActive: (Long) -> Boolean,
    private val log: (String) -> Unit
) {
    private val looperThread by lazy {
        HandlerThread("DiagnosticGpsSampler", Process.THREAD_PRIORITY_BACKGROUND).apply {
            isDaemon = true
            start()
        }
    }
    private val handler by lazy { Handler(looperThread.looper) }
    private var appContext: Context? = null
    @Volatile private var sessionToken: Long? = null
    private var manager: LocationManager? = null
    private var listener: SessionListener? = null
    private var selectedProvider: String? = null
    private var lastStatus: String? = null
    private val retry = object : Runnable {
        override fun run() {
            val token = sessionToken ?: return
            reconcile(token)
            if (sessionToken == token) handler.postDelayed(this, RETRY_INTERVAL_MS)
        }
    }

    fun start(context: Context, token: Long) {
        val app = context.applicationContext
        handler.post {
            if (!isSessionActive(token)) return@post
            handler.removeCallbacks(retry)
            stopCurrent()
            appContext = app
            sessionToken = token
            lastStatus = null
            reconcile(token)
            if (sessionToken == token) handler.postDelayed(retry, RETRY_INTERVAL_MS)
        }
    }

    fun stop(token: Long) {
        handler.post {
            if (sessionToken != token) return@post
            sessionToken = null
            handler.removeCallbacks(retry)
            stopCurrent()
            appContext = null
            lastStatus = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun reconcile(token: Long) {
        if (sessionToken != token) return
        if (!isSessionActive(token)) {
            sessionToken = null
            handler.removeCallbacks(retry)
            stopCurrent()
            appContext = null
            lastStatus = null
            return
        }
        if (!JancarMcuEventMonitor.state.value.powerAwake) {
            stopCurrent()
            return
        }
        val appContext = appContext ?: return
        val gpsEnabled = appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        if (!gpsEnabled) {
            stopCurrent()
            report("GPS_CAPTURE status=unavailable reason=preference_disabled")
            return
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            stopCurrent()
            report("GPS_CAPTURE status=unavailable reason=permission_missing")
            return
        }

        val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (locationManager == null) {
            stopCurrent()
            report("GPS_CAPTURE status=unavailable reason=location_manager_missing")
            return
        }
        val provider = runCatching {
            when {
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
        }.getOrNull()
        if (provider == null) {
            stopCurrent()
            report("GPS_CAPTURE status=unavailable reason=provider_disabled")
            return
        }
        if (provider == selectedProvider && listener != null) return

        stopCurrent()
        val sessionListener = SessionListener(token, isSessionActive, log) { changedToken, status ->
            if (sessionToken == changedToken) {
                report("GPS_CAPTURE status=$status")
                handler.post { reconcile(changedToken) }
            }
        }
        manager = locationManager
        listener = sessionListener
        val registered = runCatching {
            locationManager.requestLocationUpdates(
                provider, REQUEST_INTERVAL_MS, 0f, sessionListener, looperThread.looper
            )
        }.isSuccess
        if (registered) {
            selectedProvider = provider
            report("GPS_CAPTURE status=started provider=$provider requestedIntervalMs=$REQUEST_INTERVAL_MS")
        } else {
            stopCurrent()
            report("GPS_CAPTURE status=unavailable reason=registration_failed")
        }
    }

    private fun report(status: String) {
        if (status == lastStatus) return
        lastStatus = status
        log(status)
    }

    private fun stopCurrent() {
        val oldListener = listener
        oldListener?.active = false
        listener = null
        runCatching { oldListener?.let { manager?.removeUpdates(it) } }
        manager = null
        selectedProvider = null
    }

    private class SessionListener(
        val token: Long,
        private val isSessionActive: (Long) -> Boolean,
        private val log: (String) -> Unit,
        private val onProviderChanged: (Long, String) -> Unit
    ) : LocationListener {
        @Volatile var active = true
        private var lastSampleElapsedMs = 0L
        private var lastFixElapsedMs = 0L
        private var skippedCallbacks = 0

        override fun onLocationChanged(location: Location) {
            if (!active || !JancarMcuEventMonitor.state.value.powerAwake || !isSessionActive(token)) return
            val nowMs = SystemClock.elapsedRealtime()
            val fixMs = location.elapsedRealtimeNanos.takeIf { it > 0L }?.div(1_000_000L)
            if (fixMs != null && fixMs == lastFixElapsedMs) {
                skippedCallbacks++
                return
            }
            if (lastSampleElapsedMs > 0L && nowMs - lastSampleElapsedMs < MIN_SAMPLE_INTERVAL_MS) {
                skippedCallbacks++
                return
            }

            val gapMs = lastSampleElapsedMs.takeIf { it > 0L }?.let { nowMs - it }
            val fixGapMs = fixMs?.let { current ->
                lastFixElapsedMs.takeIf { it > 0L }?.let { current - it }
            }
            val fixAgeMs = fixMs?.takeIf { it <= nowMs }?.let { nowMs - it }
            val speedKmh = location.speed.takeIf { location.hasSpeed() && it.isFinite() && it >= 0f }
                ?.times(3.6f)
            val accuracyM = location.accuracy.takeIf {
                location.hasAccuracy() && it.isFinite() && it >= 0f
            }
            val provider = when (location.provider) {
                LocationManager.GPS_PROVIDER -> "gps"
                LocationManager.NETWORK_PROVIDER -> "network"
                else -> "other"
            }
            log(
                "GPS_SAMPLE speedKmh=${speedKmh?.format() ?: "--"} " +
                    "accuracyM=${accuracyM?.format() ?: "--"} fixAgeMs=${fixAgeMs ?: "--"} " +
                    "sampleElapsedMs=$nowMs fixElapsedMs=${fixMs ?: "--"} " +
                    "sampleGapMs=${gapMs ?: "--"} fixGapMs=${fixGapMs ?: "--"} " +
                    "skippedCallbacks=$skippedCallbacks provider=$provider source=diagnostic_session"
            )
            lastSampleElapsedMs = nowMs
            if (fixMs != null) lastFixElapsedMs = fixMs
            skippedCallbacks = 0
        }

        override fun onProviderDisabled(provider: String) {
            if (active && isSessionActive(token)) onProviderChanged(token, "provider_disabled")
        }

        override fun onProviderEnabled(provider: String) {
            if (active && isSessionActive(token)) onProviderChanged(token, "provider_enabled")
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        private fun Float.format(): String = String.format(Locale.US, "%.1f", this)
    }

    private companion object {
        const val REQUEST_INTERVAL_MS = 1_000L
        const val MIN_SAMPLE_INTERVAL_MS = 800L
        const val RETRY_INTERVAL_MS = 15_000L
    }
}
