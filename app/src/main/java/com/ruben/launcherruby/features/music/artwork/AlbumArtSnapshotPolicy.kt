package com.ruben.launcherruby.features.music.artwork

import com.ruben.launcherruby.features.music.policy.PlaybackStatus

data class AlbumArtSnapshotKey(val profileId: String, val packageName: String) {
    val normalizedProfile = profileId.trim().uppercase()
    val normalizedPackage = packageName.trim().lowercase()
    val isValid get() = normalizedProfile.isNotEmpty() && normalizedPackage.isNotEmpty()

    override fun equals(other: Any?) = other is AlbumArtSnapshotKey &&
        normalizedProfile == other.normalizedProfile &&
        normalizedPackage == other.normalizedPackage

    override fun hashCode() = 31 * normalizedProfile.hashCode() + normalizedPackage.hashCode()
}

object AlbumArtSnapshotPolicy {
    const val INITIAL_PLACEHOLDER_GRACE_MS = 1_500L
    const val HANDOFF_TIMEOUT_MS = 8_000L
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1_000L

    fun isFresh(lastModifiedMs: Long, nowMs: Long) =
        lastModifiedMs > 0L && nowMs >= lastModifiedMs && nowMs - lastModifiedMs <= MAX_AGE_MS

    fun accepts(
        requested: AlbumArtSnapshotKey,
        active: AlbumArtSnapshotKey?,
        realArtworkVersionAtRequest: Long,
        currentRealArtworkVersion: Long
    ) = requested.isValid && requested == active &&
        realArtworkVersionAtRequest == currentRealArtworkVersion

    fun missingArtworkDelay(
        hasVisibleArtwork: Boolean,
        playbackStatus: PlaybackStatus
    ): Long? = when {
        !hasVisibleArtwork -> INITIAL_PLACEHOLDER_GRACE_MS
        playbackStatus == PlaybackStatus.PAUSED -> null
        playbackStatus == PlaybackStatus.PLAYING ||
            playbackStatus == PlaybackStatus.BUFFERING -> HANDOFF_TIMEOUT_MS
        else -> INITIAL_PLACEHOLDER_GRACE_MS
    }
}
