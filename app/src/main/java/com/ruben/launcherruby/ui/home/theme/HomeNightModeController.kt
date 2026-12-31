package com.ruben.launcherruby.ui.home.theme

import android.location.Location
import android.os.SystemClock
import com.ruben.launcherruby.core.theme.NightModePolicy
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.location.SolarDaylightCalculator

/** Headlights/DRL are independent of the launcher's selected night mode. */
class HomeNightModeController(
    private val currentHour: () -> Int,
    private val nightStartHour: () -> Int,
    private val nightEndHour: () -> Int,
    private val applyMapNight: (Boolean) -> Unit,
    private val applyModeAlpha: (Float) -> Unit,
    private val solarNight: (Location) -> Boolean? = { location ->
        val nowMillis = resolveSolarNightMillis(
            locationTimeMs = location.time,
            locationElapsedNanos = location.elapsedRealtimeNanos,
            systemNowMs = System.currentTimeMillis(),
            elapsedNowMs = SystemClock.elapsedRealtime()
        )
        SolarDaylightCalculator.isNight(location.latitude, location.longitude, nowMillis)
    },
    private val distanceTo: (Location, Location) -> Float = { current, previous ->
        current.distanceTo(previous)
    },
    private val copyLocation: (Location) -> Location = ::Location
) {
    var mode: String = ""
        private set

    private var lastNight: Boolean? = null
    private var lastLocation: Location? = null

    fun setMode(mode: String) {
        this.mode = when (mode) {
            "on", "off", "gps" -> mode
            else -> "auto"
        }
    }

    fun apply() {
        applyModeAlpha(NightModePolicy.modeAlpha(mode))
        val night = resolveNight()
        if (night == lastNight) return
        lastNight = night
        applyMapNight(night)
    }

    private fun resolveNight(): Boolean = when (mode) {
        "on" -> true
        "off" -> false
        "gps" -> lastLocation?.let(solarNight) ?: scheduledNight()
        else -> scheduledNight()
    }

    private fun scheduledNight(): Boolean = NightModePolicy.isScheduledNight(
        currentHour = currentHour(),
        startHour = nightStartHour(),
        endHour = nightEndHour()
    )

    fun applyIfAutomatic() {
        if (mode == "auto" || mode == "gps") apply()
    }

    fun onLocation(location: Location) {
        val previous = lastLocation
        if (previous != null && distanceTo(location, previous) < LOCATION_REFRESH_DISTANCE_M) {
            // A cold GNSS fix can carry the firmware date until the receiver gets UTC.
            val recoveredTime = !ClockSanity.isImplausible(location.time) &&
                (ClockSanity.isImplausible(previous.time) ||
                    (previous.elapsedRealtimeNanos <= 0L && location.elapsedRealtimeNanos > 0L))
            if (!recoveredTime) return
        }
        lastLocation = copyLocation(location)
        applyIfAutomatic()
    }

    fun reapplyAfterMapInflation() {
        lastNight = null
        apply()
    }

    fun clear() {
        lastNight = null
        lastLocation = null
    }

    internal companion object {
        const val LOCATION_REFRESH_DISTANCE_M = 10_000f

        fun resolveSolarNightMillis(
            locationTimeMs: Long,
            locationElapsedNanos: Long,
            systemNowMs: Long,
            elapsedNowMs: Long
        ): Long {
            if (!ClockSanity.isImplausible(systemNowMs) || ClockSanity.isImplausible(locationTimeMs)) {
                return systemNowMs
            }
            val fixElapsedMs = locationElapsedNanos / 1_000_000L
            val deltaMs = if (locationElapsedNanos > 0L && elapsedNowMs >= fixElapsedMs) {
                elapsedNowMs - fixElapsedMs
            } else {
                0L
            }
            return locationTimeMs + deltaMs
        }
    }
}
