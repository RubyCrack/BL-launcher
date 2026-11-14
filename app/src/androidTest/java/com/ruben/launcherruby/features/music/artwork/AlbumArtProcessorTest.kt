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

    @Test fun nullArtworkDropsBothCacheReferences() {
        val raw = Bitmap.createBitmap(2048, 2048, Bitmap.Config.ARGB_8888)
        val processed = processor.scale(raw)!!
        assertNull(processor.scale(null))
        for (name in listOf("ultimaCaratulaRaw", "ultimaCaratulaProcesada")) {
            assertNull(processor.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(processor))
        }
        assertFalse(raw.isRecycled)
        assertFalse(processed.isRecycled)
        raw.recycle()
        processed.recycle()
    }

    @Test fun unchangedBitmapIsReusedUntilReset() {
        val raw = bitmap(Color.RED)
        val processed = processor.scale(raw)!!
        assertSame(processed, processor.scale(raw))
        processor.reset()
        val fresh = processor.scale(raw)!!
        assertNotSame(processed, fresh)
        assertFalse(raw.isRecycled)
        assertFalse(processed.isRecycled)
        processor.reset()
        raw.recycle()
        processed.recycle()
        fresh.recycle()
    }

    @Test fun clearedWeakReferenceDoesNotMatchReplacementBitmap() {
        val raw = bitmap(Color.RED)
        val replacement = bitmap(Color.BLUE)
        val processed = processor.scale(raw)!!
        @Suppress("UNCHECKED_CAST")
        val ref = processor.javaClass.getDeclaredField("ultimaCaratulaRaw")
            .apply { isAccessible = true }.get(processor) as java.lang.ref.WeakReference<Bitmap>
        ref.clear()
        val fresh = processor.scale(replacement)!!
        assertNotSame(processed, fresh)
        assertEquals(replacement.getPixel(0, 0), fresh.getPixel(0, 0))
        processor.reset()
        raw.recycle()
        replacement.recycle()
        processed.recycle()
        fresh.recycle()
    }

    private fun bitmap(color: Int) = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) }
}
