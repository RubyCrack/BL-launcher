package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class BluetoothMetadataContinuityTest {

    private val continuity = BluetoothMetadataContinuity(ttlMs = 5_000L)

    @Test fun mediaSessionMetadata_hasPriorityOverOem() {
        val result = continuity.resolve(
            bluetoothActive = true,
            mediaSession = track("Session song"),
            oem = track("OEM song"),
            nowMs = 1_000L
        )

        assertEquals("Session song", result.metadata.title)
        assertEquals(MetadataOrigin.MEDIA_SESSION, result.origin)
    }

    @Test fun oemMetadata_fillsEmptyMediaSession() {
        val result = continuity.resolve(true, TrackMetadata(), track("OEM song"), 1_000L)

        assertEquals("OEM song", result.metadata.title)
        assertEquals(MetadataOrigin.OEM_BLUETOOTH, result.origin)
    }

    @Test fun recentMetadata_survivesShortEmptyGap() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 1_000L)

        assertEquals(
            "Song",
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 5_999L).metadata.title
        )
        assertEquals(
            MetadataOrigin.CACHE,
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 5_999L).origin
        )
    }

    @Test fun cachedMetadata_expiresAfterFiveSeconds() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 1_000L)

        assertEquals(
            ResolvedTrackMetadata(),
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 6_000L)
        )
    }

    @Test fun leavingBluetooth_clearsCachedMetadata() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 1_000L)
        continuity.resolve(false, TrackMetadata(), TrackMetadata(), 2_000L)

        assertEquals(
            ResolvedTrackMetadata(),
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 2_500L)
        )
    }

    @Test fun negativeClockDelta_expiresAndResetsCachedMetadata() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 5_000L)

        assertEquals(
            ResolvedTrackMetadata(),
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 4_999L)
        )
        assertEquals(
            ResolvedTrackMetadata(),
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 5_100L)
        )
    }

    private fun track(title: String) = TrackMetadata(title = title, artist = "Artist")
}
