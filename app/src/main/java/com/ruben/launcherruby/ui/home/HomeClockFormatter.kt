package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeClockFormatter {
    data class ClockSnapshot(
        val time: String,
        val shortDay: String,
        val month: String,
        val dayName: String,
        val dayNumber: String
    )

    private val hour12 by lazy { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
    private val hour24 by lazy { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    private val month by lazy { SimpleDateFormat("MMMM", Locale.getDefault()) }
    private val shortDay by lazy { SimpleDateFormat("EEE", Locale.getDefault()) }
    private val dayName by lazy { SimpleDateFormat("EEEE", Locale.getDefault()) }
    private val dayNumber by lazy { SimpleDateFormat("dd", Locale.getDefault()) }

    fun snapshot(hourFormat: String): ClockSnapshot {
        val date = Date()
        val timeFormat = if (hourFormat == "12") hour12 else hour24
        return ClockSnapshot(
            time = timeFormat.format(date),
            shortDay = shortDay.format(date).uppercase(),
            month = month.format(date).uppercase(),
            dayName = dayName.format(date),
            dayNumber = dayNumber.format(date)
        )
    }
}
