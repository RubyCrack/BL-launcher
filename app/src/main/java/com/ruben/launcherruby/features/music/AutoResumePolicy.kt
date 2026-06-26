package com.ruben.launcherruby.features.music

internal object AutoResumePolicy {
    fun shouldResume(
        autoResumeEnabled: Boolean,
        launchRequested: Boolean,
        packageName: String?,
        preferredPackage: String?,
        isPlayingOrBuffering: Boolean,
        isNativeRadio: Boolean
    ): Boolean {
        if (!autoResumeEnabled) return false
        if (!launchRequested) return false
        if (isPlayingOrBuffering || isNativeRadio) return false
        return !packageName.isNullOrBlank()
    }
}
