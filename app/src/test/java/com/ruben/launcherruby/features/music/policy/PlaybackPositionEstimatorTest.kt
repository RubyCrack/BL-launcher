package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPositionEstimatorTest {

    @Test fun playing_usesPlaybackSpeedAndUpdateTime() {
        assertEquals(
            13_000L,
            PlaybackPositionEstimator.estimate(
                positionMs = 10_000L,
                durationMs = 60_000L,
                status = PlaybackStatus.PLAYING,
                playbackSpeed = 1.5f,
                positionUpdatedAtMs = 1_000L,
                fallbackUpdatedAtMs = 500L,
                nowMs = 3_000L
            )
        )
    }

    @Test fun buffering_doesNotAdvance() {
        assertEquals(
            10_000L,
            PlaybackPositionEstimator.estimate(
                10_000L, 60_000L, PlaybackStatus.BUFFERING, 1f, 1_000L, 500L, 5_000L
            )
        )
    }

    @Test fun missingUpdateTime_usesPublicationTimestampAndClampsToDuration() {
        assertEquals(
            60_000L,
            PlaybackPositionEstimator.estimate(
                59_500L, 60_000L, PlaybackStatus.PLAYING, 1f, 0L, 1_000L, 3_000L
            )
        )
    }

    @Test fun nonPositiveAnchor_doesNotExtrapolateUptime() {
        assertEquals(
            10_000L,
            PlaybackPositionEstimator.estimate(
                positionMs = 10_000L,
                durationMs = 60_000L,
                status = PlaybackStatus.PLAYING,
                playbackSpeed = 1f,
                positionUpdatedAtMs = 0L,
                fallbackUpdatedAtMs = 0L,
                nowMs = 50_000L
            )
        )
        assertEquals(
            60_000L,
            PlaybackPositionEstimator.estimate(
                positionMs = 90_000L,
                durationMs = 60_000L,
                status = PlaybackStatus.PLAYING,
                playbackSpeed = 1f,
                positionUpdatedAtMs = -5L,
                fallbackUpdatedAtMs = -1L,
                nowMs = 50_000L
            )
        )
    }
}
