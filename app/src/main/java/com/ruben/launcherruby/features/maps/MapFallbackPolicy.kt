package com.ruben.launcherruby.features.maps

internal object MapFallbackPolicy {

    enum class Mode { HIDDEN, NETWORK_WARNING, FATAL }

    fun resolve(state: MapDiagnostics.State): Mode = when {
        !state.apiKeyPresent || !state.playServicesOk -> Mode.FATAL
        state.lastErrorFatal -> Mode.FATAL
        state.lastError != null && state.lastMapReadyAgeMs == null -> Mode.FATAL
        !state.internetLikelyOk -> Mode.NETWORK_WARNING
        else -> Mode.HIDDEN
    }
}
