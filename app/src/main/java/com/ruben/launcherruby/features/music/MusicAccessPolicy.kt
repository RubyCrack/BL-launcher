package com.ruben.launcherruby.features.music

object MusicAccessPolicy {
    fun shouldShowGuidance(notificationAccessEnabled: Boolean, hasActiveMedia: Boolean): Boolean =
        !notificationAccessEnabled && !hasActiveMedia
}
