package com.ruben.launcherruby.core.updater

/** Keeps one resume request while the cancelled download is still closing. */
internal class OtaDownloadRestartGate {
    private var pendingDigest: String? = null

    fun onStartWhileActive(digest: String, phase: OtaState.Phase) {
        if (phase == OtaState.Phase.PAUSED || phase == OtaState.Phase.ERROR) {
            pendingDigest = digest
        }
    }

    fun takeAfterCompletion(phase: OtaState.Phase): String? {
        val digest = pendingDigest
        pendingDigest = null
        return digest.takeIf {
            phase == OtaState.Phase.PAUSED || phase == OtaState.Phase.ERROR
        }
    }
}
