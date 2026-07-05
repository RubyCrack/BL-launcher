package com.ruben.launcherruby.features.music.policy

object MusicAccessPolicy {
    fun shouldShowGuidance(notificationAccessEnabled: Boolean, hasActiveMedia: Boolean): Boolean =
        !notificationAccessEnabled && !hasActiveMedia
}
