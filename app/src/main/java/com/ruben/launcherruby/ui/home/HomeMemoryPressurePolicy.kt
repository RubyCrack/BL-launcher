package com.ruben.launcherruby.ui.home

import android.content.ComponentCallbacks2

@Suppress("DEPRECATION")
internal object HomeMemoryPressurePolicy {
    fun shouldReleaseUiResources(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

    fun shouldTrimMapMemory(level: Int): Boolean =
        shouldReleaseUiResources(level) && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN

    fun shouldReleaseLowMemory(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
}
