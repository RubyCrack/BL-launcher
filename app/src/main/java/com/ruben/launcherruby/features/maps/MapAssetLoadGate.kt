package com.ruben.launcherruby.features.maps

internal class MapAssetLoadGate {
    @Volatile
    var generation: Long = 0L
        private set
    @Volatile
    private var styleGeneration = 0L
    @Volatile
    private var closed = false
    @Volatile
    private var loadedStyleResId = 0

    fun shouldLoadStyle(resId: Int): Boolean = !closed && loadedStyleResId != resId

    fun beginStyleRequest(): Long = ++styleGeneration

    fun acceptsStyle(requestGeneration: Long): Boolean =
        !closed && requestGeneration == styleGeneration

    fun markStyleLoaded(resId: Int) {
        if (!closed) loadedStyleResId = resId
    }

    fun accepts(requestGeneration: Long): Boolean = !closed && requestGeneration == generation

    fun close() {
        closed = true
        generation++
        styleGeneration++
        loadedStyleResId = 0
    }
}
