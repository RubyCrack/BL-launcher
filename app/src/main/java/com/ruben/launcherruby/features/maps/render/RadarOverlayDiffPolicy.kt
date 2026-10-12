package com.ruben.launcherruby.features.maps.render

import com.ruben.launcherruby.features.maps.radar.RadarRecord

internal data class RadarOverlayRecordUpdate(
    val record: RadarRecord,
    val positionChanged: Boolean,
    val titleChanged: Boolean
)

internal data class RadarOverlayDiff(
    val idsToRemove: List<Long>,
    val recordsToAdd: List<RadarRecord>,
    val recordsToUpdate: List<RadarOverlayRecordUpdate>
) {
    val isEmpty: Boolean
        get() = idsToRemove.isEmpty() && recordsToAdd.isEmpty() && recordsToUpdate.isEmpty()
}

internal object RadarOverlayDeliveryPolicy {

    inline fun <T> resolve(
        cancelPending: () -> Unit,
        currentRecords: () -> Map<Long, T>,
        incoming: List<RadarRecord>,
        recordOf: (T) -> RadarRecord
    ): RadarOverlayDiff {
        cancelPending()
        return RadarOverlayDiffPolicy.resolve(currentRecords(), incoming, recordOf)
    }
}

internal object RadarOverlayDiffPolicy {

    inline fun <T> resolve(
        currentById: Map<Long, T>,
        incoming: List<RadarRecord>,
        recordOf: (T) -> RadarRecord
    ): RadarOverlayDiff {
        val incomingIds = incoming.asSequence().map(RadarRecord::id).toHashSet()

        val idsToRemove = currentById.keys
            .filterNot(incomingIds::contains)
            .sorted()
        val recordsToAdd = incoming.filter { it.id !in currentById }
        val recordsToUpdate = incoming.mapNotNull { record ->
            val previous = recordOf(currentById[record.id] ?: return@mapNotNull null)
            if (previous == record) return@mapNotNull null
            RadarOverlayRecordUpdate(
                record = record,
                positionChanged = previous.latitude != record.latitude ||
                    previous.longitude != record.longitude,
                titleChanged = previous.title != record.title
            )
        }

        return RadarOverlayDiff(idsToRemove, recordsToAdd, recordsToUpdate)
    }
}
