package com.ruben.launcherruby.features.maps.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRepositoryPolicyTest {

    @Test
    fun `Overpass query includes speed enforcement but excludes generic CCTV`() {
        val query = buildRadarOverpassQuery(40.4168, -3.7038)

        assertTrue(query.contains("highway\"=\"speed_camera"))
        assertTrue(query.contains("enforcement\"=\"maxspeed"))
        assertFalse(query.contains("man_made\"=\"surveillance"))
        assertFalse(query.contains("surveillance:type"))
    }

    @Test
    fun `radar coordinates require both latitude and longitude`() {
        assertNull(radarCoordinatesOrNull(40.0, -3.0, hasLatitude = true, hasLongitude = false))
        assertNull(radarCoordinatesOrNull(40.0, -3.0, hasLatitude = false, hasLongitude = true))
        assertTrue(
            radarCoordinatesOrNull(40.0, -3.0, hasLatitude = true, hasLongitude = true) != null
        )
    }

    @Test
    fun `radar coordinates reject non finite or out of range values`() {
        assertNull(radarCoordinatesOrNull(Double.NaN, -3.0, true, true))
        assertNull(radarCoordinatesOrNull(91.0, -3.0, true, true))
        assertNull(radarCoordinatesOrNull(40.0, -181.0, true, true))
    }
}
