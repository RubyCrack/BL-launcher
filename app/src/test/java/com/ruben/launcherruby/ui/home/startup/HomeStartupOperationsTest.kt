package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeStartupOperationsTest {

    @Test
    fun essentialsPreserveExactOrderAroundRuntimeOperations() {
        val calls = mutableListOf<String>()
        operations().runEssentials(
            HomeEssentialStartupActions(
                startMark = action(calls, "start"),
                claimPresentation = action(calls, "presentation"),
                finishBindings = action(calls, "bindings"),
                configureButtons = action(calls, "buttons"),
                startClock = action(calls, "clock"),
                observeData = action(calls, "observers"),
                registerTelemetry = action(calls, "telemetry"),
                runtimeOperations = listOf(
                    StartupOperation("runtime") { calls += "runtime" }
                ),
                installAutoResume = action(calls, "auto_resume"),
                scheduleAutoLaunch = action(calls, "auto_launch"),
                scheduleHealth = action(calls, "health"),
                publishMilestone = action(calls, "milestone"),
                endMark = action(calls, "end")
            )
        )

        assertEquals(
            listOf(
                "start", "presentation", "bindings", "buttons", "clock",
                "observers", "telemetry", "runtime", "auto_resume",
                "auto_launch", "health", "milestone", "end"
            ),
            calls
        )
    }

    @Test
    fun remainingStagesPreserveOrder() {
        val calls = mutableListOf<String>()
        val operations = operations()

        operations.runSecondary(
            HomeSecondaryStartupActions(
                startMark = action(calls, "secondary_start"),
                refreshWeatherPreferences = action(calls, "weather_prefs"),
                requestWeather = action(calls, "weather"),
                startMapFusion = action(calls, "fusion"),
                startPhoneCard = action(calls, "phone"),
                startDeferredClients = action(calls, "clients"),
                publishMilestone = action(calls, "secondary_milestone"),
                endMark = action(calls, "secondary_end")
            )
        )
        operations.runPermissions(
            flow = action(calls, "permissions"),
            milestone = action(calls, "permissions_milestone")
        )
        operations.runDecorative(
            HomeDecorativeStartupActions(
                claimPresentation = action(calls, "decorative_owner"),
                applyThermalMotion = action(calls, "thermal"),
                applyThemeMotion = action(calls, "theme"),
                applyAlbumArt = action(calls, "album"),
                applyEffects = action(calls, "effects"),
                startNeedleSweep = action(calls, "sweep"),
                syncLeds = action(calls, "leds"),
                publishMilestone = action(calls, "decorative_milestone")
            )
        )

        assertEquals(
            listOf(
                "secondary_start", "weather_prefs", "weather", "fusion", "phone",
                "clients", "secondary_milestone", "secondary_end",
                "permissions", "permissions_milestone",
                "decorative_owner", "thermal", "theme", "album", "effects",
                "sweep", "leds", "decorative_milestone"
            ),
            calls
        )
    }

    @Test
    fun restoreStagesPreserveOrder() {
        val calls = mutableListOf<String>()
        val operations = operations()

        operations.runRestoreEssentials(
            scheduleAutoLaunch = action(calls, "auto_launch"),
            runtimeOperations = listOf(
                StartupOperation("runtime") { calls += "runtime" }
            )
        )
        operations.runRestoreSecondary(
            refreshWeatherPreferences = action(calls, "weather_prefs"),
            requestWeather = action(calls, "weather"),
            startMapFusion = action(calls, "fusion"),
            startPhoneCard = action(calls, "phone")
        )

        assertEquals(
            listOf("auto_launch", "runtime", "weather_prefs", "weather", "fusion", "phone"),
            calls
        )
    }

    private fun operations() = HomeStartupOperations(StartupOperationRunner { _, _ -> })

    private fun action(calls: MutableList<String>, name: String): () -> Unit =
        { calls += name }
}
