package com.ruben.launcherruby.features.music.policy

internal object AutoResumeReturnPolicy {
    const val RETURN_HOME_DELAY_MS = 3_000L

    enum class Priority(val rank: Int) {
        GENERAL(0),
        READINESS(1)
    }

    fun shouldReplace(current: Priority?, incoming: Priority): Boolean =
        current == null || incoming.rank >= current.rank
}
