package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPermissionCoordinatorTest {

    @Test fun onlyOnePermissionActionCanBePending() {
        val coordinator = SettingsPermissionCoordinator()

        assertTrue(coordinator.begin(SettingsPermissionAction.STOP_LOGS))
        assertFalse(coordinator.begin(SettingsPermissionAction.EXPORT_DIAGNOSTICS))
        assertEquals(SettingsPermissionAction.STOP_LOGS, coordinator.pendingAction())
    }

    @Test fun completionConsumesActionExactlyOnce() {
        val coordinator = SettingsPermissionCoordinator()
        coordinator.begin(SettingsPermissionAction.CAPTURE_OEM_LOGCAT)

        assertEquals(
            SettingsPermissionAction.CAPTURE_OEM_LOGCAT,
            coordinator.complete()
        )
        assertNull(coordinator.complete())
    }

    @Test fun pendingActionCanBeRestoredAfterRecreation() {
        val coordinator = SettingsPermissionCoordinator()

        coordinator.restore("EXPORT_DIAGNOSTICS")

        assertEquals(SettingsPermissionAction.EXPORT_DIAGNOSTICS, coordinator.pendingAction())
    }
}
