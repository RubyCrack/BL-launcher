package com.ruben.launcherruby.features.music.policy

internal object AutoResumePolicy {
    fun shouldResume(
        autoResumeEnabled: Boolean,
        launchRequested: Boolean,
        packageName: String?,
        isPlayingOrBuffering: Boolean,
        isNativeRadio: Boolean
    ): Boolean {
        if (!autoResumeEnabled) return false
        if (!launchRequested) return false
        if (isPlayingOrBuffering || isNativeRadio) return false
        return !packageName.isNullOrBlank()
    }

    fun shouldClearLaunchRequest(
        launchRequested: Boolean,
        isPlayingOrBuffering: Boolean
    ): Boolean = launchRequested && isPlayingOrBuffering
}
