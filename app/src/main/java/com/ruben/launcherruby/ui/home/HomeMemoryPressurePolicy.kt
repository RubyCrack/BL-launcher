package com.ruben.launcherruby.ui.home

import android.content.ComponentCallbacks2

@Suppress("DEPRECATION")
internal object HomeMemoryPressurePolicy {
    fun shouldTrimMapMemory(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

    fun shouldReleaseLowMemory(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
}
