package com.ruben.launcherruby.features.music

internal object AutoResumeReturnPolicy {
    const val RETURN_HOME_DELAY_MS = 2_000L

    fun shouldReturnHome(autoResumeTriggered: Boolean, packageName: String?): Boolean =
        autoResumeTriggered && !packageName.isNullOrBlank()
}
