package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeSnapshot

/**
 * Tracks immutable runtime record publications without scanning their contents.
 * Selection-only snapshots retain the same list identity; cache/network deliveries
 * publish a new immutable list. Attaching a map always replays the current dataset.
 */
internal class HomeRadarRecordDeliveryGate {
    private var currentRecords: List<RadarRecord>? = null
    private var currentRevision = 0L
    private var deliveredRevision = NO_REVISION
    private var mapAttached = false

    fun onSnapshot(snapshot: RadarRuntimeSnapshot): List<RadarRecord>? {
        updateCurrent(snapshot.records)
        if (!mapAttached || deliveredRevision == currentRevision) return null
        deliveredRevision = currentRevision
        return requireNotNull(currentRecords)
    }

    fun onMapAttached(snapshot: RadarRuntimeSnapshot): List<RadarRecord> {
        mapAttached = true
        return replayCurrent(snapshot)
    }

    fun replayCurrent(snapshot: RadarRuntimeSnapshot): List<RadarRecord> {
        updateCurrent(snapshot.records)
        deliveredRevision = currentRevision
        return requireNotNull(currentRecords)
    }

    private fun updateCurrent(records: List<RadarRecord>) {
        if (currentRecords === records) return
        currentRecords = records
        currentRevision++
    }

    private companion object {
        const val NO_REVISION = -1L
    }
}
