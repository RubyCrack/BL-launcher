package com.ruben.launcherruby.features.maps

internal class MapAssetLoadGate {
    var generation: Long = 0L
        private set
    private var closed = false
    private var loadedStyleResId = 0

    fun shouldLoadStyle(resId: Int): Boolean = !closed && loadedStyleResId != resId

    fun markStyleLoaded(resId: Int) {
        if (!closed) loadedStyleResId = resId
    }

    fun accepts(requestGeneration: Long): Boolean = !closed && requestGeneration == generation

    fun close() {
        closed = true
        generation++
        loadedStyleResId = 0
    }
}
