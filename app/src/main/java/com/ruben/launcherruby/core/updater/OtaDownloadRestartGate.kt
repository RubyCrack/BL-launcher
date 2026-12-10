package com.ruben.launcherruby.core.updater

internal data class OtaDownloadAttempt(val digest: String, val generation: Long)

/** Keeps one resume request while the cancelled download is still closing. */
internal class OtaDownloadRestartGate {
    private var pending: OtaDownloadAttempt? = null

    fun onStartWhileActive(attempt: OtaDownloadAttempt, phase: OtaState.Phase): Boolean {
        if (phase == OtaState.Phase.PAUSED || phase == OtaState.Phase.ERROR || phase == OtaState.Phase.AVAILABLE) {
            pending = attempt
            return true
        }
        return false
    }

    fun take(): OtaDownloadAttempt? = pending.also { pending = null }
}
