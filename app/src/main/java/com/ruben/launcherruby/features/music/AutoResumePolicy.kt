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
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return false
        val preferred = preferredPackage?.takeIf { it.isNotBlank() } ?: return false
        return pkg == preferred
    }
}
