package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.features.maps.radar.RadarSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapSafetyStateTest {
    @Test fun expiredPositionHidesDistanceAndLateDeliveryCannotRestoreIt() {
        val radar = RadarRecord(7L, 40.4, -3.7, "Radar 50")
        val selection = RadarSelection(radar, 300f, ahead = true)
        try {
            MapSafetyState.setRadarPositionFresh(true)
            MapSafetyState.updateRadar(selection, RadarRuntimeStatus.READY)
            assertEquals("300 m", MapSafetyState.state.value.radar?.distanceText)
            MapSafetyState.setRadarPositionFresh(false)
            assertNull(MapSafetyState.state.value.radar)
            assertEquals(RadarRuntimeStatus.READY, MapSafetyState.state.value.radarStatus)
            MapSafetyState.updateRadar(selection, RadarRuntimeStatus.STALE_CACHE)
            assertNull(MapSafetyState.state.value.radar)
            MapSafetyState.setRadarPositionFresh(true)
            MapSafetyState.updateRadar(selection.copy(distanceMeters = 180f), RadarRuntimeStatus.READY)
            assertEquals("180 m", MapSafetyState.state.value.radar?.distanceText)
        } finally { MapSafetyState.setRadarPositionFresh(false) }
    }

    @Test fun unavailableSelectionClearsTheVisibleRadarWithoutKeepingTheDataset() {
        MapSafetyState.setRadarPositionFresh(true)
        try {
            MapSafetyState.updateRadar(RadarSelection(RadarRecord(1, 0.0, 0.0, "Radar"), 100f, true), RadarRuntimeStatus.READY)
            MapSafetyState.updateRadar(null, RadarRuntimeStatus.UNAVAILABLE)
            assertNull(MapSafetyState.state.value.radar)
            assertEquals(RadarRuntimeStatus.UNAVAILABLE, MapSafetyState.state.value.radarStatus)
        } finally { MapSafetyState.setRadarPositionFresh(false) }
    }
}
