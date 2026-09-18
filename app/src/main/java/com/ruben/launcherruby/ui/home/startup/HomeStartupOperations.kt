package com.ruben.launcherruby.ui.home.startup

internal data class HomeEssentialStartupActions(
    val startMark: () -> Unit,
    val claimPresentation: () -> Unit,
    val finishBindings: () -> Unit,
    val configureButtons: () -> Unit,
    val startClock: () -> Unit,
    val observeData: () -> Unit,
    val registerTelemetry: () -> Unit,
    val runtimeOperations: List<StartupOperation>,
    val installAutoResume: () -> Unit,
    val scheduleAutoLaunch: () -> Unit,
    val scheduleHealth: () -> Unit,
    val publishMilestone: () -> Unit,
    val endMark: () -> Unit
)

internal data class HomeSecondaryStartupActions(
    val startMark: () -> Unit,
    val refreshWeatherPreferences: () -> Unit,
    val requestWeather: () -> Unit,
    val startMapFusion: () -> Unit,
    val startPhoneCard: () -> Unit,
    val startDeferredClients: () -> Unit,
    val publishMilestone: () -> Unit,
    val endMark: () -> Unit
)

internal data class HomeDecorativeStartupActions(
    val claimPresentation: () -> Unit,
    val applyThermalMotion: () -> Unit,
    val applyThemeMotion: () -> Unit,
    val applyAlbumArt: () -> Unit,
    val applyEffects: () -> Unit,
    val startNeedleSweep: () -> Unit,
    val syncLeds: () -> Unit,
    val publishMilestone: () -> Unit
)

internal class HomeStartupOperations(
    private val runner: StartupOperationRunner
) {
    fun runEssentials(actions: HomeEssentialStartupActions) {
        runner.run(
            listOf(
                operation("essentials.start_mark", actions.startMark),
                operation("essentials.presentation_owner", actions.claimPresentation),
                operation("essentials.deferred_bindings", actions.finishBindings),
                operation("essentials.buttons", actions.configureButtons),
                operation("essentials.clock", actions.startClock),
                operation("essentials.observers", actions.observeData),
                operation("essentials.telemetry", actions.registerTelemetry)
            ) + actions.runtimeOperations + listOf(
                operation("essentials.auto_resume_callback", actions.installAutoResume),
                operation("essentials.auto_launch", actions.scheduleAutoLaunch),
                operation("essentials.health", actions.scheduleHealth),
                operation("essentials.milestone", actions.publishMilestone),
                operation("essentials.end_mark", actions.endMark)
            )
        )
    }

    fun runSecondary(actions: HomeSecondaryStartupActions) {
        runner.run(
            listOf(
                operation("secondary.start_mark", actions.startMark),
                operation("secondary.weather_preferences", actions.refreshWeatherPreferences),
                operation("secondary.weather_request", actions.requestWeather),
                operation("secondary.map_fusion", actions.startMapFusion),
                operation("secondary.phone_card", actions.startPhoneCard),
                operation("secondary.deferred_clients", actions.startDeferredClients),
                operation("secondary.milestone", actions.publishMilestone),
                operation("secondary.end_mark", actions.endMark)
            )
        )
    }

    fun runPermissions(flow: () -> Unit, milestone: () -> Unit) {
        runner.run(
            listOf(
                operation("permissions.flow", flow),
                operation("permissions.milestone", milestone)
            )
        )
    }

    fun runDecorative(actions: HomeDecorativeStartupActions) {
        runner.run(
            listOf(
                operation("decorative.presentation_owner", actions.claimPresentation),
                operation("decorative.thermal_motion", actions.applyThermalMotion),
                operation("decorative.theme_motion", actions.applyThemeMotion),
                operation("decorative.album_art", actions.applyAlbumArt),
                operation("decorative.effects", actions.applyEffects),
                operation("decorative.needle_sweep", actions.startNeedleSweep),
                operation("decorative.leds", actions.syncLeds),
                operation("decorative.milestone", actions.publishMilestone)
            )
        )
    }

    fun runRestoreEssentials(
        scheduleAutoLaunch: () -> Unit,
        runtimeOperations: List<StartupOperation>
    ) {
        runner.run(
            listOf(
                operation("resume.essentials.auto_launch", scheduleAutoLaunch)
            ) + runtimeOperations
        )
    }

    fun runRestoreSecondary(
        refreshWeatherPreferences: () -> Unit,
        requestWeather: () -> Unit,
        startMapFusion: () -> Unit,
        startPhoneCard: () -> Unit
    ) {
        runner.run(
            listOf(
                operation("resume.secondary.weather_preferences", refreshWeatherPreferences),
                operation("resume.secondary.weather_request", requestWeather),
                operation("resume.secondary.map_fusion", startMapFusion),
                operation("resume.secondary.phone_card", startPhoneCard)
            )
        )
    }

    private fun operation(name: String, action: () -> Unit) =
        StartupOperation(name, action)
}
