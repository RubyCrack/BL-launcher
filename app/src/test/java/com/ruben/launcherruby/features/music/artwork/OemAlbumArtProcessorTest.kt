package com.ruben.launcherruby.features.music.artwork

import org.junit.Assert.*
import org.junit.Test

class OemAlbumArtProcessorTest {
    @Test fun rawArgbRequiresBoundedDimensionsAndAnExactByteCount() {
        assertTrue(OemAlbumArtProcessor.validPixels(1, 1, 4))
        assertTrue(OemAlbumArtProcessor.validPixels(1024, 1024, 4_194_304))
        for ((width, height, size) in listOf(Triple(0, 1, 4), Triple(1, -1, 4),
            Triple(1025, 1, 4100), Triple(Int.MAX_VALUE, Int.MAX_VALUE, 4), Triple(2, 2, 15), Triple(2, 2, 17))) {
            assertFalse(OemAlbumArtProcessor.validPixels(width, height, size))
        }
    }
}
