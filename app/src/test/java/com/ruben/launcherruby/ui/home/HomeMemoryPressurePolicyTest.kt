package com.ruben.launcherruby.ui.home

import android.content.ComponentCallbacks2
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class HomeMemoryPressurePolicyTest {
    @Test
    fun runningLowAndCriticalReleaseRegenerableUiResourcesWhileForegrounded() {
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseUiResources(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseUiResources(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
    }

    @Test
    fun hiddenAndMoreSevereLevelsReleaseRegenerableUiResources() {
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseUiResources(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseUiResources(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun runningModerateDoesNotDropResourcesPrematurely() {
        assertFalse(HomeMemoryPressurePolicy.shouldReleaseUiResources(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
    }

    @Test
    fun lowMemoryMatchesCriticalModerateAndCompleteLevelsOnly() {
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertFalse(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertFalse(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(HomeMemoryPressurePolicy.shouldReleaseLowMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
    }

    @Test
    fun trimMapMemoryExcludesUiHiddenAndLowForegroundTrimOnly() {
        assertFalse(HomeMemoryPressurePolicy.shouldTrimMapMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(HomeMemoryPressurePolicy.shouldTrimMapMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertTrue(HomeMemoryPressurePolicy.shouldTrimMapMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(HomeMemoryPressurePolicy.shouldTrimMapMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(HomeMemoryPressurePolicy.shouldTrimMapMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(HomeMemoryPressurePolicy.shouldTrimMapMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }
}
