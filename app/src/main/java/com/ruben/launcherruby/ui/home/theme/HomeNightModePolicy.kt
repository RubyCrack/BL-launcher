package com.ruben.launcherruby.ui.home.theme

object HomeNightModePolicy {

    fun modeAlpha(mode: String): Float = when (mode) {
        "on" -> 1f
        "off" -> 0.4f
        else -> 0.75f
    }

    fun isScheduledNight(currentHour: Int, startHour: Int, endHour: Int): Boolean {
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
