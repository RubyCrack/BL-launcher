package com.ruben.launcherruby.features.music.policy

internal object AutoResumeReturnPolicy {
    const val RETURN_HOME_DELAY_MS = 3_000L

    fun delayMs(mode: String): Long? = when (mode) {
        "30s" -> 30_000L
        "1m" -> 60_000L
        else -> null
    }
}
