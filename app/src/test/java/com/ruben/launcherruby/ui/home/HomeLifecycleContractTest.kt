package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeLifecycleContractTest {
    @Test
    fun stopAndPause_preserveSuperCallOrdering() {
        val events = mutableListOf<String>()
        val lifecycle = lifecycle(events)

        lifecycle.onStop { events += "stop:super" }
        lifecycle.onPause { events += "pause:super" }

        assertEquals(
            listOf(
                "stop:before",
                "stop:super",
                "pause:before",
                "pause:super",
                "pause:after"
            ),
            events
        )
    }

    @Test
    fun destroy_preservesPreAndPostSuperReleaseOrdering() {
        val events = mutableListOf<String>()
        val lifecycle = lifecycle(events)

        lifecycle.onDestroy { events += "destroy:super" }

        assertEquals(
            listOf("destroy:before", "destroy:super", "destroy:after"),
            events
        )
    }

    @Test
    fun memoryCallbacks_releaseUiResourcesOnlyWhenRequired() {
        val events = mutableListOf<String>()
        val lifecycle = lifecycle(events)

        lifecycle.onTrimMemory(releaseUiResources = false) {
            events += "trim-visible:super"
        }
        lifecycle.onTrimMemory(releaseUiResources = true) {
            events += "trim-hidden:super"
        }
        lifecycle.onLowMemory { events += "low:super" }

        assertEquals(
            listOf(
                "trim-visible:super",
                "memory",
                "trim-hidden:super",
                "memory",
                "release-ui",
                "low:super",
                "memory",
                "release-ui"
            ),
            events
        )
    }

    private fun lifecycle(events: MutableList<String>) = HomeLifecycleDelegate(
        stopBeforeSuper = { events += "stop:before" },
        pauseBeforeSuper = { events += "pause:before" },
        pauseAfterSuper = { events += "pause:after" },
        destroyBeforeSuper = { events += "destroy:before" },
        destroyAfterSuper = { events += "destroy:after" },
        memoryPressure = { events += "memory" },
        releaseUiResources = { events += "release-ui" }
    )
}
