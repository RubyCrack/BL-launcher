package com.ruben.launcherruby.ui.settings

object AutoReturnSettingPolicy {
    const val NEVER = "never"
    const val THIRTY_SECONDS = "30s"
    const val ONE_MINUTE = "1m"

    fun normalize(value: String?): String = when (value) {
        NEVER, THIRTY_SECONDS, ONE_MINUTE -> value
        else -> THIRTY_SECONDS
    }
}
