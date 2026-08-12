package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTeardownCoordinatorTest {

    @Test
    fun run_releasesTransientUiBeforeControllersAndTabs() {
        val coordinator = SettingsTeardownCoordinator()
        val events = mutableListOf<String>()

        coordinator.run(
            releaseTransientUi = { events += "transient-ui" },
            releaseControllers = { events += "controllers" },
            clearTabs = { events += "tabs" }
        )

        assertEquals(listOf("transient-ui", "controllers", "tabs"), events)
    }

    @Test
    fun run_ignoresRepeatedExecution() {
        val coordinator = SettingsTeardownCoordinator()
        val events = mutableListOf<String>()

        repeat(2) {
            coordinator.run(
                releaseTransientUi = { events += "transient-ui" },
                releaseControllers = { events += "controllers" },
                clearTabs = { events += "tabs" }
            )
        }

        assertEquals(listOf("transient-ui", "controllers", "tabs"), events)
    }
}
