package com.ruben.launcherruby.features.music.artwork

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlbumArtProcessorTest {
    private val processor = AlbumArtProcessor()

    @Test fun replacementBitmapUpdatesArtwork() {
        val first = bitmap(Color.RED)
        val second = bitmap(Color.BLUE)
        val oldArtwork = processor.scale(first)!!
        val newArtwork = processor.scale(second)!!
        assertNotSame(oldArtwork, newArtwork)
        assertEquals(second.getPixel(0, 0), newArtwork.getPixel(0, 0))
    }

    @Test fun mutatedBitmapUpdatesArtwork() {
        val raw = bitmap(Color.RED)
        val oldArtwork = processor.scale(raw)!!
        raw.eraseColor(Color.BLUE)
        val newArtwork = processor.scale(raw)!!
        assertNotSame(oldArtwork, newArtwork)
        assertEquals(raw.getPixel(0, 0), newArtwork.getPixel(0, 0))
    }

    @Test fun unchangedBitmapIsReused() {
        val raw = bitmap(Color.RED)
        val first = processor.scale(raw)
        assertSame(first, processor.scale(raw))
        assertNull(processor.scale(null))
    }

    private fun bitmap(color: Int) = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) }
}
