package com.ruben.launcherruby.features.maps.location

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SolarDaylightCalculatorTest {

    @Test
    fun implausibleClocksReturnNullSoCallerFallsBackToSchedule() {
        val madridLat = 40.4168
        val madridLng = -3.7038

        assertNull(SolarDaylightCalculator.isNight(madridLat, madridLng, nowMillis = 0L))
        // AC8257 GNSS firmware epoch (2018-06-03T12:00:00Z)
        assertNull(SolarDaylightCalculator.isNight(madridLat, madridLng, nowMillis = 1_528_027_200_000L))
        // Corrupt far-future RTC (> 2036-01-01)
        assertNull(SolarDaylightCalculator.isNight(madridLat, madridLng, nowMillis = 2_200_000_000_000L))
    }

    @Test
    fun invalidCoordinatesReturnNull() {
        val plausibleNoon = utcMillis(2026, Calendar.MARCH, 20, 12, 0)
        assertNull(SolarDaylightCalculator.isNight(91.0, 0.0, plausibleNoon))
        assertNull(SolarDaylightCalculator.isNight(-91.0, 0.0, plausibleNoon))
        assertNull(SolarDaylightCalculator.isNight(0.0, 181.0, plausibleNoon))
        assertNull(SolarDaylightCalculator.isNight(Double.NaN, 0.0, plausibleNoon))
    }

    @Test
    fun equinoxAndSolsticeResolveDayAndNightInMadrid() {
        withDefaultTimeZone("UTC") {
            val madridLat = 40.4168
            val madridLng = -3.7038

            assertEquals(false, SolarDaylightCalculator.isNight(madridLat, madridLng, utcMillis(2026, Calendar.MARCH, 20, 12, 0)))
            assertEquals(true, SolarDaylightCalculator.isNight(madridLat, madridLng, utcMillis(2026, Calendar.MARCH, 20, 23, 0)))

            assertEquals(false, SolarDaylightCalculator.isNight(madridLat, madridLng, utcMillis(2026, Calendar.JUNE, 21, 18, 30)))
            assertEquals(true, SolarDaylightCalculator.isNight(madridLat, madridLng, utcMillis(2026, Calendar.DECEMBER, 21, 18, 30)))
        }
    }

    @Test
    fun timezoneWrapAroundWhereSunriseExceedsSunsetInDefaultTimezone() {
        // Los Angeles in UTC: sunrise ~13:00 UTC, sunset ~01:00 UTC next day (sunriseLocal > sunsetLocal).
        withDefaultTimeZone("UTC") {
            val laLat = 34.0522
            val laLng = -118.2437

            assertEquals(true, SolarDaylightCalculator.isNight(laLat, laLng, utcMillis(2026, Calendar.MARCH, 20, 4, 0)))
            assertEquals(false, SolarDaylightCalculator.isNight(laLat, laLng, utcMillis(2026, Calendar.MARCH, 20, 20, 0)))
        }
    }

    @Test
    fun polarMidnightSunAndPolarNightReturnNull() {
        withDefaultTimeZone("UTC") {
            val svalbardLat = 78.2232
            val svalbardLng = 15.6267

            assertNull(SolarDaylightCalculator.isNight(svalbardLat, svalbardLng, utcMillis(2026, Calendar.JUNE, 21, 12, 0)))
            assertNull(SolarDaylightCalculator.isNight(svalbardLat, svalbardLng, utcMillis(2026, Calendar.DECEMBER, 21, 12, 0)))
        }
    }

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month, day, hour, minute, 0)
        }.timeInMillis

    private fun withDefaultTimeZone(id: String, block: () -> Unit) {
        val previous = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(id))
        try {
            block()
        } finally {
            TimeZone.setDefault(previous)
        }
    }
}
