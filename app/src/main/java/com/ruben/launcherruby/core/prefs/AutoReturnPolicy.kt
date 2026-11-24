package com.ruben.launcherruby.core.prefs

object AutoReturnPolicy {
    const val NEVER = "never"
    const val THIRTY_SECONDS = "30s"
    const val ONE_MINUTE = "1m"
    const val RETURN_HOME_DELAY_MS = 3_000L

    /** Normalizes persisted UI preferences; unrecognized/null values default to "30s". */
    fun normalize(value: String?): String = when (value) {
        NEVER, THIRTY_SECONDS, ONE_MINUTE -> value
        else -> THIRTY_SECONDS
    }

    /** Returns null for "never" or unrecognized runtime values (fail-safe: skip auto-return). */
    fun delayMs(mode: String?): Long? = when (mode) {
        THIRTY_SECONDS -> 30_000L
        ONE_MINUTE -> 60_000L
        else -> null
    }
}
