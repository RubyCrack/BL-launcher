package com.ruben.launcherruby.features.music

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

        assertEquals("Session song", result.title)
    }

    @Test fun oemMetadata_fillsEmptyMediaSession() {
        val result = continuity.resolve(true, TrackMetadata(), track("OEM song"), 1_000L)

        assertEquals("OEM song", result.title)
    }

    @Test fun recentMetadata_survivesShortEmptyGap() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 1_000L)

        assertEquals(
            "Song",
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 5_999L).title
        )
    }

    @Test fun cachedMetadata_expiresAfterFiveSeconds() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 1_000L)

        assertEquals(
            TrackMetadata(),
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 6_000L)
        )
    }

    @Test fun leavingBluetooth_clearsCachedMetadata() {
        continuity.resolve(true, track("Song"), TrackMetadata(), 1_000L)
        continuity.resolve(false, TrackMetadata(), TrackMetadata(), 2_000L)

        assertEquals(
            TrackMetadata(),
            continuity.resolve(true, TrackMetadata(), TrackMetadata(), 2_500L)
        )
    }

    private fun track(title: String) = TrackMetadata(title = title, artist = "Artist")
}
