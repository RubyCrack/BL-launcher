package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot

import org.junit.Assert.assertEquals
import org.junit.Test

class GpsSpeedSnapshotTest {
    @Test fun gpsKeepsCanonicalKmhAndRealSampleTime() {
        assertEquals(GpsSpeedSnapshot(1_000L, 50), GpsSpeedSnapshot.from(13.888889f, 1_000L))
        assertEquals(GpsSpeedSnapshot(1_000L, 0), GpsSpeedSnapshot.from(0f, 1_000L))
    }

    @Test fun locationsWithoutValidSpeedCannotPublishAFalseZero() {
        listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f).forEach {
            assertEquals(GpsSpeedSnapshot(0L, -1), GpsSpeedSnapshot.from(it, 1_000L))
        }
        assertEquals(GpsSpeedSnapshot(0L, -1), GpsSpeedSnapshot.from(10f, 0L))
    }

    @Test fun unitsAreConvertedOnceAndUnavailableDataStaysUnavailable() {
        assertEquals("50", HomeTelemetryFormatter.formatSpeed(50, true))
        assertEquals("31", HomeTelemetryFormatter.formatSpeed(50, false))
        assertEquals("0", HomeTelemetryFormatter.formatSpeed(0, false))
        assertEquals("--", HomeTelemetryFormatter.formatSpeed(null, false))
        assertEquals("mph", HomeTelemetryFormatter.speedUnit(false))
        assertEquals("km/h", HomeTelemetryFormatter.speedUnit(true))
    }
}
