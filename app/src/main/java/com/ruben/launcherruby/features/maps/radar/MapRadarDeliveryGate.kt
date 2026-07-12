package com.ruben.launcherruby.features.maps.radar

internal class MapRadarDeliveryGate {
    private var enabled = false
    private var released = false
    private var generation = 0L

    fun enable() {
        if (!released) enabled = true
    }

    fun disable() {
        enabled = false
        generation++
    }

    fun release() {
        released = true
        disable()
    }

    fun newRequest(): Long? = if (enabled && !released) ++generation else null

    fun accepts(requestGeneration: Long): Boolean =
        enabled && !released && requestGeneration == generation
}
