package com.ruben.launcherruby.features.maps.location

import com.ruben.launcherruby.core.time.ClockSanity
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

object SolarDaylightCalculator {

    fun isNight(latitude: Double, longitude: Double, nowMillis: Long = System.currentTimeMillis()): Boolean? {
        if (ClockSanity.isImplausible(nowMillis)) return null
        if (latitude !in LATITUDE_MIN..LATITUDE_MAX || longitude !in LONGITUDE_MIN..LONGITUDE_MAX) return null

        val timeZone = TimeZone.getDefault()
        val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val dayOfYear = calendar.get(Calendar.DAY_OF_YEAR)
        val offsetMinutes = timeZone.getOffset(nowMillis) / MILLIS_PER_MINUTE

        val sunriseUtc = calculateUtcHour(dayOfYear, latitude, longitude, sunrise = true) ?: return null
        val sunsetUtc = calculateUtcHour(dayOfYear, latitude, longitude, sunrise = false) ?: return null
        val sunriseLocal = normalizeMinutes((sunriseUtc * MINUTES_PER_HOUR).toInt() + offsetMinutes)
        val sunsetLocal = normalizeMinutes((sunsetUtc * MINUTES_PER_HOUR).toInt() + offsetMinutes)
        val nowLocal = calendar.get(Calendar.HOUR_OF_DAY) * MINUTES_PER_HOUR + calendar.get(Calendar.MINUTE)

        return if (sunriseLocal < sunsetLocal) {
            nowLocal < sunriseLocal || nowLocal >= sunsetLocal
        } else {
            nowLocal >= sunsetLocal && nowLocal < sunriseLocal
        }
    }

    private fun calculateUtcHour(
        dayOfYear: Int,
        latitude: Double,
        longitude: Double,
        sunrise: Boolean
    ): Double? {
        val longitudeHour = longitude / DEGREES_PER_HOUR
        val baseHour = if (sunrise) SUNRISE_BASE_HOUR else SUNSET_BASE_HOUR
        val approximateTime = dayOfYear + ((baseHour - longitudeHour) / HOURS_PER_DAY)
        val meanAnomaly = (SUN_MEAN_MOTION * approximateTime) - SUN_MEAN_ANOMALY_OFFSET
        val trueLongitude = normalizeDegrees(
            meanAnomaly +
                SIN_M_COEFFICIENT * sinDegrees(meanAnomaly) +
                SIN_2M_COEFFICIENT * sinDegrees(2.0 * meanAnomaly) +
                SUN_TRUE_LONGITUDE_OFFSET
        )
        val rightAscensionRaw = normalizeDegrees(toDegrees(atan(RA_TAN_COEFFICIENT * tanDegrees(trueLongitude))))
        val longitudeQuadrant = floor(trueLongitude / QUADRANT_DEGREES) * QUADRANT_DEGREES
        val rightAscensionQuadrant = floor(rightAscensionRaw / QUADRANT_DEGREES) * QUADRANT_DEGREES
        val rightAscensionHours = (rightAscensionRaw + longitudeQuadrant - rightAscensionQuadrant) / DEGREES_PER_HOUR

        val sinDeclination = SIN_DECLINATION_COEFFICIENT * sinDegrees(trueLongitude)
        val cosDeclination = cos(asin(sinDeclination))
        val cosHourAngle = (cosDegrees(OFFICIAL_ZENITH_DEGREES) - sinDeclination * sinDegrees(latitude)) /
            (cosDeclination * cosDegrees(latitude))
        if (cosHourAngle !in -1.0..1.0) return null

        val hourAngleDegrees = if (sunrise) {
            FULL_CIRCLE_DEGREES - toDegrees(acos(cosHourAngle))
        } else {
            toDegrees(acos(cosHourAngle))
        }
        val hourAngleHours = hourAngleDegrees / DEGREES_PER_HOUR
        val localMeanTime = hourAngleHours + rightAscensionHours -
            APPROX_TIME_COEFFICIENT * approximateTime -
            LOCAL_MEAN_TIME_OFFSET

        return normalizeHours(localMeanTime - longitudeHour)
    }

    private fun normalizeMinutes(minutes: Int): Int =
        ((minutes % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY

    private fun normalizeHours(hours: Double): Double =
        ((hours % HOURS_PER_DAY) + HOURS_PER_DAY) % HOURS_PER_DAY

    private fun normalizeDegrees(degrees: Double): Double =
        ((degrees % FULL_CIRCLE_DEGREES) + FULL_CIRCLE_DEGREES) % FULL_CIRCLE_DEGREES

    private fun sinDegrees(degrees: Double): Double = sin(Math.toRadians(degrees))
    private fun cosDegrees(degrees: Double): Double = cos(Math.toRadians(degrees))
    private fun tanDegrees(degrees: Double): Double = tan(Math.toRadians(degrees))
    private fun toDegrees(radians: Double): Double = Math.toDegrees(radians)

    private const val LATITUDE_MIN = -90.0
    private const val LATITUDE_MAX = 90.0
    private const val LONGITUDE_MIN = -180.0
    private const val LONGITUDE_MAX = 180.0
    private const val MILLIS_PER_MINUTE = 60_000
    private const val MINUTES_PER_HOUR = 60
    private const val MINUTES_PER_DAY = 1_440
    private const val HOURS_PER_DAY = 24.0
    private const val DEGREES_PER_HOUR = 15.0
    private const val SUNRISE_BASE_HOUR = 6.0
    private const val SUNSET_BASE_HOUR = 18.0
    private const val SUN_MEAN_MOTION = 0.9856
    private const val SUN_MEAN_ANOMALY_OFFSET = 3.289
    private const val SIN_M_COEFFICIENT = 1.916
    private const val SIN_2M_COEFFICIENT = 0.020
    private const val SUN_TRUE_LONGITUDE_OFFSET = 282.634
    private const val RA_TAN_COEFFICIENT = 0.91764
    private const val QUADRANT_DEGREES = 90.0
    private const val SIN_DECLINATION_COEFFICIENT = 0.39782
    private const val OFFICIAL_ZENITH_DEGREES = 90.833
    private const val FULL_CIRCLE_DEGREES = 360.0
    private const val APPROX_TIME_COEFFICIENT = 0.06571
    private const val LOCAL_MEAN_TIME_OFFSET = 6.622
}
