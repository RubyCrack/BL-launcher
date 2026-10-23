package com.ruben.launcherruby.features.maps

internal object MapFallbackPolicy {

    enum class Mode { HIDDEN, NETWORK_WARNING, FATAL }

    enum class FatalReason {
        MISSING_CONFIGURATION,
        PLAY_SERVICES,
        STARTUP_FAILURE
    }

    data class Presentation(
        val mode: Mode,
        val fatalReason: FatalReason? = null
    )

    fun resolve(state: MapDiagnostics.State): Presentation = when {
        state.isApiKeyMissing -> Presentation(Mode.FATAL, FatalReason.MISSING_CONFIGURATION)
        state.isPlayServicesUnavailable -> Presentation(Mode.FATAL, FatalReason.PLAY_SERVICES)
        state.lastErrorFatal ->
            Presentation(Mode.FATAL, FatalReason.STARTUP_FAILURE)
        state.lastError != null && state.lastMapReadyAgeMs == null ->
            Presentation(Mode.FATAL, FatalReason.STARTUP_FAILURE)
        state.isNetworkReportedUnavailable -> Presentation(Mode.NETWORK_WARNING)
        else -> Presentation(Mode.HIDDEN)
    }
}
