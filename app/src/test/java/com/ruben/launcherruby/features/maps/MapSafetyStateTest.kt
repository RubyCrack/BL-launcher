package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.features.maps.radar.RadarSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MapSafetyStateTest {
    @Test
    fun expiredPositionHidesDistanceWithoutDiscardingRadarRecords() {
        val radar = RadarRecord(7L, 40.4, -3.7, "Radar 50")
        val records = listOf(radar)
        val selection = RadarSelection(radar, 300f, ahead = true)

        MapSafetyState.setRadarPositionFresh(true)
        MapSafetyState.updateRadar(records, selection, RadarRuntimeStatus.READY)
        assertEquals("300 m", MapSafetyState.state.value.radar?.distanceText)

        MapSafetyState.setRadarPositionFresh(false)
        assertNull(MapSafetyState.state.value.radar)
        assertNull(MapSafetyState.state.value.radarSelection)
        assertSame(records, MapSafetyState.state.value.radarRecords)
        assertEquals(RadarRuntimeStatus.READY, MapSafetyState.state.value.radarStatus)

        // Una entrega tardía de red o caché no debe resucitar la distancia caducada.
        MapSafetyState.updateRadar(records, selection, RadarRuntimeStatus.STALE_CACHE)
        assertNull(MapSafetyState.state.value.radar)

        MapSafetyState.setRadarPositionFresh(true)
        MapSafetyState.updateRadar(records, RadarSelection(radar, 180f, ahead = true), RadarRuntimeStatus.READY)
        assertEquals("180 m", MapSafetyState.state.value.radar?.distanceText)
        MapSafetyState.setRadarPositionFresh(false)
    }

    @Test
    fun selectionUpdatesRetainTheImmutableTwoThousandRecordPublication() {
        val records = List(2_000) { index ->
            RadarRecord(index.toLong(), 40.0, -3.0, "Radar $index")
        }

        MapSafetyState.updateRadar(records, selection = null, status = RadarRuntimeStatus.READY)

        assertSame(records, MapSafetyState.state.value.radarRecords)
    }
}
