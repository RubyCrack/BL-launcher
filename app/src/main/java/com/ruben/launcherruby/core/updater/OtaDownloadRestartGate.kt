package com.ruben.launcherruby.core.updater

/** Keeps one resume request while the cancelled download is still closing. */
internal class OtaDownloadRestartGate {
    private var pendingDigest: String? = null

    fun onStartWhileActive(digest: String, phase: OtaState.Phase): Boolean {
        if (phase == OtaState.Phase.PAUSED || phase == OtaState.Phase.ERROR || phase == OtaState.Phase.AVAILABLE) {
            pendingDigest = digest
            return true
        }
        return false
    }

    fun takeAfterCompletion(phase: OtaState.Phase): String? {
        val digest = pendingDigest
        pendingDigest = null
        return digest.takeIf {
            phase == OtaState.Phase.PAUSED || phase == OtaState.Phase.ERROR || phase == OtaState.Phase.AVAILABLE
        }
    }

    fun clear(): String? = pendingDigest.also { pendingDigest = null }
}
