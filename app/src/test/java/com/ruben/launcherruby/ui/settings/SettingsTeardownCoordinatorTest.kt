package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
            releaseControllers = listOf({ events += "controllers" }),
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
                releaseControllers = listOf({ events += "controllers" }),
                clearTabs = { events += "tabs" }
            )
        }

        assertEquals(listOf("transient-ui", "controllers", "tabs"), events)
    }

    @Test
    fun run_continuesCleanupWhenTransientUiReleaseFails() {
        val coordinator = SettingsTeardownCoordinator()
        val events = mutableListOf<String>()
        val failure = IllegalStateException("transient UI failure")

        val returned = coordinator.run(
            releaseTransientUi = {
                events += "transient-ui"
                throw failure
            },
            releaseControllers = listOf(
                { events += "general" },
                { events += "music" },
                { events += "app-selector" },
                { events += "health-actions" },
                { events += "connections" },
                { events += "wifi" },
                { events += "sidebar" }
            ),
            clearTabs = { events += "tabs" }
        )

        assertSame(failure, returned)
        assertEquals(
            listOf(
                "transient-ui",
                "general",
                "music",
                "app-selector",
                "health-actions",
                "connections",
                "wifi",
                "sidebar",
                "tabs"
            ),
            events
        )
    }

    @Test
    fun run_continuesAfterMiddleControllerFailureAndRetainsFirstFailure() {
        val coordinator = SettingsTeardownCoordinator()
        val events = mutableListOf<String>()
        val firstFailure = IllegalStateException("music failure")
        val laterFailure = IllegalArgumentException("wifi failure")
        val tabsFailure = IllegalStateException("tabs failure")

        val returned = coordinator.run(
            releaseTransientUi = { events += "transient-ui" },
            releaseControllers = listOf(
                { events += "general" },
                {
                    events += "music"
                    throw firstFailure
                },
                { events += "app-selector" },
                { events += "health-actions" },
                { events += "connections" },
                {
                    events += "wifi"
                    throw laterFailure
                },
                { events += "sidebar" }
            ),
            clearTabs = {
                events += "tabs"
                throw tabsFailure
            }
        )

        assertSame(firstFailure, returned)
        assertEquals(
            listOf(
                "transient-ui",
                "general",
                "music",
                "app-selector",
                "health-actions",
                "connections",
                "wifi",
                "sidebar",
                "tabs"
            ),
            events
        )
    }

    @Test
    fun run_reportsTabsFailureAfterAllControllers() {
        val coordinator = SettingsTeardownCoordinator()
        val events = mutableListOf<String>()
        val tabsFailure = IllegalStateException("tabs failure")

        val returned = coordinator.run(
            releaseTransientUi = { events += "transient-ui" },
            releaseControllers = listOf(
                { events += "controller-one" },
                { events += "controller-two" }
            ),
            clearTabs = {
                events += "tabs"
                throw tabsFailure
            }
        )

        assertSame(tabsFailure, returned)
        assertEquals(
            listOf("transient-ui", "controller-one", "controller-two", "tabs"),
            events
        )
    }

    @Test
    fun run_ignoresReentrantAndRepeatedCallsAfterFailure() {
        lateinit var coordinator: SettingsTeardownCoordinator
        val events = mutableListOf<String>()
        val firstFailure = IllegalStateException("controller failure")
        var reentrantResult: RuntimeException? = firstFailure
        coordinator = SettingsTeardownCoordinator()

        val returned = coordinator.run(
            releaseTransientUi = {
                events += "transient-ui"
                reentrantResult = coordinator.run(
                    releaseTransientUi = { events += "reentrant-transient-ui" },
                    releaseControllers = listOf({ events += "reentrant-controller" }),
                    clearTabs = { events += "reentrant-tabs" }
                )
            },
            releaseControllers = listOf(
                {
                    events += "controller"
                    throw firstFailure
                },
                { events += "later-controller" }
            ),
            clearTabs = { events += "tabs" }
        )

        assertSame(firstFailure, returned)
        assertNull(reentrantResult)
        assertEquals(
            listOf("transient-ui", "controller", "later-controller", "tabs"),
            events
        )

        val repeatedResult = coordinator.run(
            releaseTransientUi = { events += "repeated-transient-ui" },
            releaseControllers = listOf({ events += "repeated-controller" }),
            clearTabs = { events += "repeated-tabs" }
        )

        assertNull(repeatedResult)
        assertEquals(
            listOf("transient-ui", "controller", "later-controller", "tabs"),
            events
        )
    }

    @Test
    fun run_propagatesFatalErrorWithoutContinuingCleanup() {
        val coordinator = SettingsTeardownCoordinator()
        val events = mutableListOf<String>()
        val fatal = Error("fatal teardown failure")
        var observed: Error? = null

        try {
            coordinator.run(
                releaseTransientUi = {
                    events += "transient-ui"
                    throw fatal
                },
                releaseControllers = listOf({ events += "controller" }),
                clearTabs = { events += "tabs" }
            )
        } catch (error: Error) {
            observed = error
        }

        assertSame(fatal, observed)
        assertEquals(listOf("transient-ui"), events)
        assertNull(
            coordinator.run(
                releaseTransientUi = { events += "repeated-transient-ui" },
                releaseControllers = listOf({ events += "repeated-controller" }),
                clearTabs = { events += "repeated-tabs" }
            )
        )
        assertEquals(listOf("transient-ui"), events)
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
            "settingsHealthActionsControllerDelegate.isInitialized()",
            "settingsHealthActionsControllerDelegate.value.dismissDialogs()",
            "settingsConnectionsSectionControllerDelegate.isInitialized()",
            "settingsConnectionsSectionController.clear()",
            "settingsWifiControllerDelegate.isInitialized()",
            "settingsWifiControllerDelegate.value.destroy()",
            "sidebarControllerDelegate.isInitialized()",
            "sidebarController.clear()",
            "tabHostController.clear()",
            "android.util.Log.e",
            "super.onDestroy()"
        )
        assertTrue(onDestroy.contains("releaseControllers = listOf("))
        assertTrue(onDestroy.contains("try {"))
        assertTrue(onDestroy.contains("finally {"))
        assertEquals(
            0,
            KotlinSourceContract.occurrences(onDestroy, "settingsMusicController.dismissDialogs()")
        )
        listOf(
            "settingsDisplayController",
            "settingsImageController.",
            "settingsThemeController",
            "settingsUiStyler"
        ).forEach { controller ->
            assertFalse("Teardown must not initialize $controller", onDestroy.contains(controller))
        }
        assertTrue(
            "super.onDestroy() must remain the final statement inside finally",
            KotlinSourceContract.normalize(onDestroy).endsWith("finally{super.onDestroy()}}")
        )
    }
}
