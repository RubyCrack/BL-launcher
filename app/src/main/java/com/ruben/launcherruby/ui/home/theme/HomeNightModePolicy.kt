package com.ruben.launcherruby.ui.home.theme

object HomeNightModePolicy {

    fun isNight(
        mode: String,
        currentHour: Int,
        startHour: Int,
        endHour: Int,
        solarNight: Boolean?
    ): Boolean = when (mode) {
        "on" -> true
        "off" -> false
        "gps" -> solarNight ?: isScheduledNight(currentHour, startHour, endHour)
        else -> isScheduledNight(currentHour, startHour, endHour)
    }

    fun modeAlpha(mode: String): Float = when (mode) {
        "on" -> 1f
        "off" -> 0.4f
        else -> 0.75f
    }

    private fun isScheduledNight(currentHour: Int, startHour: Int, endHour: Int): Boolean {
        val hour = currentHour.coerceIn(0, 23)
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(0, 23)
        if (start == end) return true
        return if (start < end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }
}

