package com.ruben.launcherruby.ui.home.theme

import android.location.Location
import com.ruben.launcherruby.features.maps.location.SolarDaylightCalculator

class HomeNightModeController(
    private val currentHour: () -> Int,
    private val nightStartHour: () -> Int,
    private val nightEndHour: () -> Int,
    private val applyHeadlightTheme: (Boolean?) -> Unit,
    private val applyMapNight: (Boolean) -> Unit,
    private val applyModeAlpha: (Float) -> Unit,
    private val solarNight: (Location) -> Boolean? = {
        SolarDaylightCalculator.isNight(it.latitude, it.longitude)
    },
    private val distanceTo: (Location, Location) -> Float = { current, previous ->
        current.distanceTo(previous)
    },
    private val copyLocation: (Location) -> Location = ::Location
) {
    var mode: String = ""
        private set

    private var lastLights: Boolean? = null
    private var lastNight: Boolean? = null
    private var lastLocation: Location? = null

    fun setMode(mode: String) {
        this.mode = mode
    }

    fun apply() {
        applyModeAlpha(HomeNightModePolicy.modeAlpha(mode))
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

    private fun scheduledNight(): Boolean = HomeNightModePolicy.isNight(
        mode = "auto",
        currentHour = currentHour(),
        startHour = nightStartHour(),
        endHour = nightEndHour(),
        solarNight = null
    )

    fun applyIfAutomatic() {
        if (mode == "auto" || mode == "gps") apply()
    }

    fun onLightsChanged(lights: Boolean?) {
        if (mode == "on" || mode == "off") return
        if (lights == lastLights) return
        lastLights = lights
        applyHeadlightTheme(lights)
    }

    fun onLocation(location: Location) {
        val previous = lastLocation
        if (previous != null && distanceTo(location, previous) < LOCATION_REFRESH_DISTANCE_M) return
        lastLocation = copyLocation(location)
        applyIfAutomatic()
    }

    fun reapplyAfterMapInflation() {
        lastNight = null
        apply()
    }

    fun clear() {
        lastLights = null
        lastNight = null
        lastLocation = null
    }

    private companion object {
        const val LOCATION_REFRESH_DISTANCE_M = 10_000f
    }
}
