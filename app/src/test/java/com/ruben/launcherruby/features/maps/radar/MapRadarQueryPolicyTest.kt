package com.ruben.launcherruby.features.maps.radar

import org.junit.Assert.assertEquals
import org.junit.Test

class MapRadarQueryPolicyTest {
    @Test
    fun returnsExplicitSkipReasons() {
        assertEquals(
            RadarQueryDecision.Disabled,
            decideRadarQuery(enabled = false, mapAvailable = true, refreshNeeded = true, repositoryReady = true)
        )
        assertEquals(
            RadarQueryDecision.MapUnavailable,
            decideRadarQuery(enabled = true, mapAvailable = false, refreshNeeded = true, repositoryReady = true)
        )
        assertEquals(
            RadarQueryDecision.RefreshNotNeeded,
            decideRadarQuery(enabled = true, mapAvailable = true, refreshNeeded = false, repositoryReady = true)
        )
        assertEquals(
            RadarQueryDecision.RepositoryBusy,
            decideRadarQuery(enabled = true, mapAvailable = true, refreshNeeded = true, repositoryReady = false)
        )
        assertEquals(
            RadarQueryDecision.Query,
            decideRadarQuery(enabled = true, mapAvailable = true, refreshNeeded = true, repositoryReady = true)
        )
    }

    @Test
    fun networkQueryDiagnosticsDeclareTheirSource() {
        assertEquals(
            "RADAR_QUERY_START zoom=12.0 source=network",
            networkRadarDiagnostic("RADAR_QUERY_START zoom=12.0")
        )
    }
}
