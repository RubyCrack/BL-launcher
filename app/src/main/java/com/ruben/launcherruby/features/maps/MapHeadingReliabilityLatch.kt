package com.ruben.launcherruby.features.maps

internal data class MapHeadingUpdate(
    val bearing: Float,
    val isReliable: Boolean
)

/** Keeps directional camera heading stable across low-speed GPS bearing noise. */
internal class MapHeadingReliabilityLatch {
    private var isReliable = false
    private var lastReliableBearing = 0f

    fun update(speedMps: Float, bearing: Float?): MapHeadingUpdate {
        isReliable = when {
            isReliable -> speedMps >= EXIT_SPEED_MPS
            bearing != null -> speedMps >= ENTER_SPEED_MPS
            else -> false
        }
        if (isReliable && bearing != null) lastReliableBearing = bearing
        return MapHeadingUpdate(lastReliableBearing, isReliable)
    }

    fun reset() {
        isReliable = false
        lastReliableBearing = 0f
    }

    private companion object {
        const val ENTER_SPEED_MPS = 2.5f
        const val EXIT_SPEED_MPS = 1.5f
    }
}
