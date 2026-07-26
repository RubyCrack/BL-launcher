package com.ruben.launcherruby.features.music.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumArtSnapshotSizingPolicyTest {

    @Test fun invalidDimensions_returnNoSnapshotSize() {
        assertNull(AlbumArtSnapshotSizingPolicy.resolve(0, 300))
        assertNull(AlbumArtSnapshotSizingPolicy.resolve(300, 0))
        assertNull(AlbumArtSnapshotSizingPolicy.resolve(-1, 300))
    }

    @Test fun imageWithinLimit_keepsItsDimensions() {
        assertEquals(
            AlbumArtSnapshotSize(width = 300, height = 300, estimatedBytes = 180_000),
            AlbumArtSnapshotSizingPolicy.resolve(300, 300)
        )
    }

    @Test fun oversizedImage_scalesProportionallyToMaximumSide() {
        assertEquals(
            AlbumArtSnapshotSize(width = 512, height = 256, estimatedBytes = 262_144),
            AlbumArtSnapshotSizingPolicy.resolve(2_048, 1_024)
        )
        assertEquals(4, AlbumArtSnapshotSizingPolicy.sampleSizeFor(2_048, 1_024))
    }

    @Test fun approximateSample_requiresCopyToOriginalBoundsTarget() {
        val targetSize = AlbumArtSnapshotSizingPolicy.resolve(1_025, 1_024)!!

        assertEquals(AlbumArtSnapshotSize(width = 512, height = 511, estimatedBytes = 523_264), targetSize)
        assertTrue(AlbumArtSnapshotSizingPolicy.requiresCopy(512, 512, targetSize))
    }

    @Test fun narrowImage_keepsEachSideAtLeastOnePixel() {
        assertEquals(
            AlbumArtSnapshotSize(width = 1, height = 512, estimatedBytes = 1_024),
            AlbumArtSnapshotSizingPolicy.resolve(1, Int.MAX_VALUE)
        )
    }

    @Test fun resolvedImage_neverExceedsBitmapMemoryBudget() {
        val size = AlbumArtSnapshotSizingPolicy.resolve(Int.MAX_VALUE, Int.MAX_VALUE)!!

        assertTrue(size.estimatedBytes <= 512 * 512 * 2)
    }
}
