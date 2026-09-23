package com.ruben.launcherruby.features.music.policy

import android.media.session.PlaybackState

/** Confirms a background play request before treating startup music as ready. */
internal object BackgroundMusicResumePolicy {
    const val CONFIRM_DELAY_MS = 3_000L

    enum class Decision { SKIP, CONFIRMED, OPEN_APP }

    fun allowsPlayAction(actions: Long): Boolean =
        actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L

    fun decideAfterDelay(
        hostAvailable: Boolean,
        homeForeground: Boolean,
        settingsForeground: Boolean,
        playbackActive: Boolean
    ): Decision = when {
        !hostAvailable || !homeForeground || settingsForeground -> Decision.SKIP
        playbackActive -> Decision.CONFIRMED
        else -> Decision.OPEN_APP
    }
}
