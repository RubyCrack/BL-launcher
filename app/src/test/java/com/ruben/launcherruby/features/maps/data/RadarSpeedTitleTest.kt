package com.ruben.launcherruby.features.maps.data

import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.Assert.assertEquals
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadarSpeedTitleTest {
    @Test fun validSpeedUnitsStillUseTheExistingConversions() {
        for ((speed, expected) in listOf("50" to 50, "20 mph" to 32, "10 knots" to 18)) {
            val json = """{"elements":[{"type":"node","id":1,"lat":40.0,"lon":-3.0,"tags":{"maxspeed":"$speed"}}]}"""
            assertEquals("Radar · $expected km/h", RadarRepository().parseRadarResponse(json).single().title)
        }
    }

    @Test fun invalidNumericSpeedMustRemainUnknownRatherThanInventALimit() {
        for (speed in listOf("NaN", "Infinity", "1e100", "-5", "0", "0.9", "1e100 mph")) {
            val json = """{"elements":[{"type":"node","id":1,"lat":40.0,"lon":-3.0,"tags":{"maxspeed":"$speed"}}]}"""
            val record = RadarRepository().parseRadarResponse(json).single()
            assertEquals(speed, "Radar", record.title)
        }
    }
}
