package com.ruben.launcherruby.features.maps.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRepositoryPolicyTest {

    @Test
    fun `Overpass query requests only physical speed camera nodes`() {
        val query = buildRadarOverpassQuery(40.4168, -3.7038)

        assertTrue(query.contains("node[\"highway\"=\"speed_camera\"]"))
        assertTrue(query.contains("around:10000,40.4168,-3.7038"))
        assertTrue(query.contains("out body"))
        assertFalse(query.contains("nwr"))
        assertFalse(query.contains("enforcement\"=\"maxspeed"))
        assertFalse(query.contains("out center"))
        assertFalse(query.contains("out tags"))
    }

    @Test
    fun `A62 node fixture preserves coordinates while parsing`() {
        val fixture = requireNotNull(javaClass.getResource("/radar/a62_speed_cameras.json"))
            .readText()

        val records = RadarRepository().parseRadarResponse(fixture)

        assertEquals(2, records.size)
        assertEquals(41.123456, records[0].latitude, 0.0)
        assertEquals(-5.123456, records[0].longitude, 0.0)
        assertEquals(41.123789, records[1].latitude, 0.0)
        assertEquals(-5.124321, records[1].longitude, 0.0)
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
