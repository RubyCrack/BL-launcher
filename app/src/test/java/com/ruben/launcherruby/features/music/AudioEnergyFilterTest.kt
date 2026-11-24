package com.ruben.launcherruby.features.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioEnergyFilterTest {

    @Test fun calibratesOnFirstFrameAndDetectsMusicalBassEnergy() {
        val filter = AudioEnergyFilter()
        val musicalFft = fftWithSingleBin(size = 256, bin = 1, mag = 100)

        assertFalse(filter.analyze(musicalFft, samplingRateHz = 44100))
        assertTrue(filter.analyze(musicalFft, samplingRateHz = 44100))
    }

    @Test fun silenceDropsToFalseAfterHoldFramesExpire() {
        val filter = AudioEnergyFilter()
        val musicalFft = fftWithSingleBin(size = 256, bin = 1, mag = 100)
        val silentFft = ByteArray(256)

        assertFalse(filter.analyze(musicalFft, samplingRateHz = 44100))
        assertTrue(filter.analyze(musicalFft, samplingRateHz = 44100))

        // Smoothing decay + hold counter keep active briefly before dropping.
        var stayedActive = 0
        repeat(40) {
            if (filter.analyze(silentFft, samplingRateHz = 44100)) stayedActive++
        }
        assertTrue("Expected hold frames to decay within 40 frames, got $stayedActive", stayedActive in 15..35)
        assertFalse(filter.analyze(silentFft, samplingRateHz = 44100))
    }

    @Test fun systemSoundOnlyInHighBand_isRejected() {
        val filter = AudioEnergyFilter()
        // At 44100 Hz and bufSize=256 (~172 Hz/bin), bin 25 (~4300 Hz) sits in the system band.
        val systemFft = fftWithSingleBin(size = 256, bin = 25, mag = 120)

        assertFalse(filter.analyze(systemFft, samplingRateHz = 44100))
        assertFalse(filter.analyze(systemFft, samplingRateHz = 44100))
    }

    @Test fun resetClearsEnergyStateWithoutDiscardingCalibration() {
        val filter = AudioEnergyFilter()
        val musicalFft = fftWithSingleBin(size = 256, bin = 1, mag = 100)

        assertFalse(filter.analyze(musicalFft, samplingRateHz = 44100))
        assertTrue(filter.analyze(musicalFft, samplingRateHz = 44100))

        filter.reset()

        // Keeping calibration allows immediate detection on the very first post-reset frame.
        assertTrue(filter.analyze(musicalFft, samplingRateHz = 44100))
    }

    @Test fun shortOrCorruptBuffer_returnsFalseSafely() {
        val filter = AudioEnergyFilter()
        assertFalse(filter.analyze(ByteArray(2), samplingRateHz = 44100))
    }

    private fun fftWithSingleBin(size: Int, bin: Int, mag: Int): ByteArray =
        ByteArray(size).apply {
            this[bin * 2] = mag.toByte()
            this[bin * 2 + 1] = mag.toByte()
        }
}
