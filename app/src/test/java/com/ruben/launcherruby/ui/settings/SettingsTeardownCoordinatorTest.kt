package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTeardownCoordinatorTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt"
    ).readText()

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

    @Test
    fun activityTeardownGuardsLazyControllersAndPreservesCleanupOrder() {
        val onDestroy = KotlinSourceContract.methodBody(activity, "onDestroy")

        StylingSourceContractAssertions.assertOrdered(
            onDestroy,
            "dialogoActivo?.dismiss()",
            "dialogoActivo = null",
            "settingsGeneralControllerDelegate.isInitialized()",
            "settingsGeneralControllerDelegate.value.dismissDialogs()",
            "settingsMusicControllerDelegate.isInitialized()",
            "settingsMusicControllerDelegate.value.dismissDialogs()",
            "settingsAppSelectorControllerDelegate.isInitialized()",
            "settingsAppSelectorControllerDelegate.value.dismissDialogs()",
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsConnectionsSectionController.clear()",
            "settingsWifiControllerDelegate.isInitialized()",
            "settingsWifiControllerDelegate.value.destroy()",
            "sidebarControllerDelegate.isInitialized()",
            "sidebarController.clear()",
            "tabHostController.clear()",
            "super.onDestroy()"
        )
        assertEquals(
            0,
            KotlinSourceContract.occurrences(onDestroy, "settingsMusicController.dismissDialogs()")
        )
        listOf(
            "settingsDisplayController",
            "settingsImageController",
            "settingsThemeController",
            "settingsUiStyler"
        ).forEach { controller ->
            assertFalse("Teardown must not initialize $controller", onDestroy.contains(controller))
        }
        assertTrue(
            "super.onDestroy() must remain the final Activity statement",
            KotlinSourceContract.normalize(onDestroy).endsWith("super.onDestroy()}")
        )
    }
}
