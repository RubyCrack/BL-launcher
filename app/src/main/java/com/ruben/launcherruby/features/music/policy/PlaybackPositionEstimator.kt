package com.ruben.launcherruby.features.music.policy

object PlaybackPositionEstimator {
    fun estimate(
        positionMs: Long,
        durationMs: Long,
        status: PlaybackStatus,
        playbackSpeed: Float,
        positionUpdatedAtMs: Long,
        fallbackUpdatedAtMs: Long,
        nowMs: Long
    ): Long {
        val boundedPosition = positionMs.coerceAtLeast(0L)
        if (status != PlaybackStatus.PLAYING || playbackSpeed <= 0f) {
            return boundedPosition.coerceAtMost(durationMs.coerceAtLeast(0L))
        }
        val anchorMs = positionUpdatedAtMs.takeIf { it > 0L } ?: fallbackUpdatedAtMs
        val elapsedMs = (nowMs - anchorMs).coerceAtLeast(0L)
        val predicted = boundedPosition + (elapsedMs * playbackSpeed).toLong()
        return predicted.coerceIn(0L, durationMs.coerceAtLeast(0L))
    }
}
