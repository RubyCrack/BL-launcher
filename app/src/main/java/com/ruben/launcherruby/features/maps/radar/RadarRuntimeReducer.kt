package com.ruben.launcherruby.features.maps.radar

internal object RadarRuntimeReducer {

    fun reduce(
        previous: RadarRuntimeSnapshot,
        event: RadarRuntimeEvent
    ): RadarRuntimeSnapshot = when (event) {
        is RadarRuntimeEvent.SetEnabled -> reduceEnabled(previous, event.enabled)
        is RadarRuntimeEvent.CacheDelivered -> reduceCache(previous, event)
        is RadarRuntimeEvent.NetworkDelivered -> reduceNetwork(previous, event)
        is RadarRuntimeEvent.NetworkFailed -> reduceNetworkFailure(previous, event)
        is RadarRuntimeEvent.SelectionChanged -> reduceSelection(previous, event)
    }

    private fun reduceEnabled(
        previous: RadarRuntimeSnapshot,
        enabled: Boolean
    ): RadarRuntimeSnapshot {
        if (!enabled) return RadarRuntimeSnapshot()
        if (previous.status != RadarRuntimeStatus.DISABLED) return previous
        return RadarRuntimeSnapshot(status = RadarRuntimeStatus.SEARCHING)
    }

    private fun reduceCache(
        previous: RadarRuntimeSnapshot,
        event: RadarRuntimeEvent.CacheDelivered
    ): RadarRuntimeSnapshot {
        if (previous.status == RadarRuntimeStatus.DISABLED) return previous
        val keepDegraded = previous.lastErrorCode != null &&
            (previous.status == RadarRuntimeStatus.STALE_CACHE ||
                previous.status == RadarRuntimeStatus.UNAVAILABLE)
        return previous.copy(
            status = if (event.stale || keepDegraded) {
                RadarRuntimeStatus.STALE_CACHE
            } else {
                RadarRuntimeStatus.READY
            },
            source = RadarRuntimeSource.CACHE,
            records = event.records.toList(),
            selection = null,
            lastErrorCode = previous.lastErrorCode.takeIf { keepDegraded },
            updatedAtElapsedMs = event.nowElapsedMs
        )
    }

    private fun reduceNetwork(
        previous: RadarRuntimeSnapshot,
        event: RadarRuntimeEvent.NetworkDelivered
    ): RadarRuntimeSnapshot {
        if (previous.status == RadarRuntimeStatus.DISABLED) return previous
        return previous.copy(
            status = RadarRuntimeStatus.READY,
            source = RadarRuntimeSource.NETWORK,
            records = event.records.toList(),
            selection = null,
            lastErrorCode = null,
            updatedAtElapsedMs = event.nowElapsedMs
        )
    }

    private fun reduceNetworkFailure(
        previous: RadarRuntimeSnapshot,
        event: RadarRuntimeEvent.NetworkFailed
    ): RadarRuntimeSnapshot {
        if (previous.status == RadarRuntimeStatus.DISABLED) return previous

        if (
            previous.source == RadarRuntimeSource.CACHE &&
            previous.records.isNotEmpty()
        ) {
            return previous.copy(
                status = RadarRuntimeStatus.STALE_CACHE,
                lastErrorCode = event.reason,
                updatedAtElapsedMs = event.nowElapsedMs
            )
        }

        return previous.copy(
            status = RadarRuntimeStatus.UNAVAILABLE,
            source = RadarRuntimeSource.NONE,
            records = emptyList(),
            selection = null,
            lastErrorCode = event.reason,
            updatedAtElapsedMs = event.nowElapsedMs
        )
    }

    private fun reduceSelection(
        previous: RadarRuntimeSnapshot,
        event: RadarRuntimeEvent.SelectionChanged
    ): RadarRuntimeSnapshot {
        if (previous.status == RadarRuntimeStatus.DISABLED) return previous
        return previous.copy(
            selection = event.selection,
            updatedAtElapsedMs = event.nowElapsedMs
        )
    }
}
