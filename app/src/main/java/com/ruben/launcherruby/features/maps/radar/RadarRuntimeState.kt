package com.ruben.launcherruby.features.maps.radar

internal enum class RadarRuntimeStatus {
    DISABLED,
    SEARCHING,
    READY,
    STALE_CACHE,
    UNAVAILABLE,
}

internal enum class RadarRuntimeSource { NONE, CACHE, NETWORK }

internal data class RadarRuntimeSnapshot(
    val status: RadarRuntimeStatus = RadarRuntimeStatus.DISABLED,
    val source: RadarRuntimeSource = RadarRuntimeSource.NONE,
    val records: List<RadarRecord> = emptyList(),
    val selection: RadarSelection? = null,
    val lastErrorCode: String? = null,
    val updatedAtElapsedMs: Long = 0L,
)

internal sealed interface RadarRuntimeEvent {
    data class SetEnabled(val enabled: Boolean) : RadarRuntimeEvent
    data class CacheDelivered(
        val records: List<RadarRecord>,
        val stale: Boolean,
        val nowElapsedMs: Long,
        val selection: RadarSelection? = null,
    ) : RadarRuntimeEvent
    data class NetworkDelivered(
        val records: List<RadarRecord>,
        val nowElapsedMs: Long,
        val selection: RadarSelection? = null,
    ) : RadarRuntimeEvent
    data class NetworkFailed(
        val reason: String,
        val nowElapsedMs: Long,
    ) : RadarRuntimeEvent
    data class SelectionChanged(
        val selection: RadarSelection?,
        val nowElapsedMs: Long,
    ) : RadarRuntimeEvent
}
