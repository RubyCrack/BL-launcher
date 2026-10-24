package com.ruben.launcherruby.ui.views

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropGeometry
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicBackdropScrimTest {
    @Test fun centerRetainsSharpArtworkBoundaryWithoutSoftwareBlur() {
        val source = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawColor(Color.RED)
        canvas.drawRect(160f, 0f, 320f, 180f, Paint().apply { color = Color.BLUE })
        val output = requireNotNull(BlurUtils.createMusicBackdrop(source,
            HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CLASSIC, 320, 180)))
        try {
            assertTrue(Color.red(output.getPixel(159, 90)) > 0)
            assertEquals(output.getPixel(100, 90), output.getPixel(159, 90))
            assertTrue(Color.blue(output.getPixel(160, 90)) > 0)
            assertEquals(output.getPixel(220, 90), output.getPixel(160, 90))
        } finally { output.recycle(); source.recycle() }
    }

    @Test fun whiteArtworkHasSmoothPerimeterFadesAndSafeOpaqueContentEverywhere() {
        val source = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            for (profile in HomeMusicBackdropProfile.entries) {
                val output = requireNotNull(BlurUtils.createMusicBackdrop(source, HomeMusicBackdropGeometry(profile, 320, 180)))
                try {
                    for (y in 0 until output.height) for (x in 0 until output.width) {
                        val color = output.getPixel(x, y)
                        assertEquals(255, Color.alpha(color))
                        assertTrue(maxOf(Color.red(color), Color.green(color), Color.blue(color)) <= 76)
                    }
                    assertTrue(Color.red(output.getPixel(0, 90)) < Color.red(output.getPixel(160, 90)))
                    assertTrue(Color.red(output.getPixel(160, 0)) < Color.red(output.getPixel(160, 90)))
                    for (x in 1..40) {
                        val before = Color.red(output.getPixel(x - 1, 90))
                        val after = Color.red(output.getPixel(x, 90))
                        assertTrue("Discontinuous fade at $x", after - before in 0..3)
                    }
                } finally { output.recycle() }
            }
        } finally { source.recycle() }
    }
}
