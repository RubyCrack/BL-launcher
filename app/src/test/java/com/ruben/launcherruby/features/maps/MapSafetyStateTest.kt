package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import org.junit.Assert.assertSame
import org.junit.Test

class MapSafetyStateTest {
    @Test
    fun selectionUpdatesRetainTheImmutableTwoThousandRecordPublication() {
        val records = List(2_000) { index ->
            RadarRecord(index.toLong(), 40.0, -3.0, "Radar $index")
        }

        MapSafetyState.updateRadar(records, selection = null, status = RadarRuntimeStatus.READY)

        assertSame(records, MapSafetyState.state.value.radarRecords)
    }
}
