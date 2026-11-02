package com.ruben.launcherruby.ui.home

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeClockFormatterTest {
    @Test fun sameInstanceRefreshesTimeAndCalendarAfterZoneChanges() {
        val previous = TimeZone.getDefault()
        try {
            val formatter = HomeClockFormatter()
            for (zone in listOf("GMT-12:00", "GMT+14:00", "UTC")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                for (format in listOf("12", "24")) {
                    assertEquals(HomeClockFormatter().snapshot(format), formatter.snapshot(format))
                }
            }
        } finally {
            TimeZone.setDefault(previous)
        }
    }
}
