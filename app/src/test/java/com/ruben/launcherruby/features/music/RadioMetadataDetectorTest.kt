package com.ruben.launcherruby.features.music

import android.app.Application
import android.media.MediaMetadata
import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioMetadataDetectorTest {

    private val detector = RadioMetadataDetector()

    @Test fun emptyMetadataWhileBufferingOrPlaying_isNotMisclassifiedAsRadio() {
        val emptyMeta = MediaMetadata.Builder().build()

        assertFalse(detector.esRadioGenerica(null, playback(PlaybackState.STATE_BUFFERING)))
        assertFalse(detector.esRadioGenerica(emptyMeta, playback(PlaybackState.STATE_PLAYING)))
    }

    @Test fun numericTrackTitleWithoutRadioUnit_isNotMisclassifiedAsRadio() {
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "99.9")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Track Artist")
            .build()

        assertFalse(detector.esRadioGenerica(meta, playback(PlaybackState.STATE_PLAYING)))
    }

    @Test fun explicitFrequencyUnitWithoutDuration_detectsGenericRadio() {
        for (title in listOf("99.9 FM", "101.5 MHz", "100,3 KHz", "89.1 AM")) {
            val meta = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .build()
            assertTrue("Expected radio for $title", detector.esRadioGenerica(meta, playback(PlaybackState.STATE_PLAYING)))
        }
    }

    @Test fun stationDashSongWithoutDuration_detectsGenericRadioUnlessDurationKnown() {
        val stream = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Rock FM - Classic Hit")
            .build()
        val timedTrack = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Rock FM - Classic Hit")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 180_000L)
            .build()

        assertTrue(detector.esRadioGenerica(stream, playback(PlaybackState.STATE_PLAYING)))
        assertFalse(detector.esRadioGenerica(timedTrack, playback(PlaybackState.STATE_PLAYING)))
    }

    @Test fun extraerFrecuencia_normalizesCommaAndAllowsBareFrequencyForKnownRadio() {
        assertEquals("100.3", detector.extraerFrecuencia("100,3 MHz"))
        assertEquals("101.5", detector.extraerFrecuencia("101.5"))
        assertNull(detector.extraerFrecuencia("No frequency"))
    }

    private fun playback(state: Int): PlaybackState =
        PlaybackState.Builder().setState(state, 0L, 1f).build()
}
