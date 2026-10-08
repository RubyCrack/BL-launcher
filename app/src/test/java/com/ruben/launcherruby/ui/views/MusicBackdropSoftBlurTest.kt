package com.ruben.launcherruby.ui.views

import org.junit.Assert.*
import org.junit.Test

class MusicBackdropSoftBlurTest {
    @Test fun whiteArtworkStaysUniformIncludingClampedEdges() {
        val pixels = IntArray(35) { -1 }
        MusicBackdropSoftBlur.apply(pixels, 7, 5, 8)
        assertTrue(pixels.all { it == -1 })
    }

    @Test fun sharpBoundarySoftensWithoutDestroyingDistantColor() {
        val pixels = IntArray(21 * 3) { if (it % 21 < 10) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        MusicBackdropSoftBlur.apply(pixels, 21, 3, 2)
        assertEquals(0xFFFF0000.toInt(), pixels[0])
        assertEquals(0xFF0000FF.toInt(), pixels[20])
        val edge = pixels[10]
        assertTrue(((edge ushr 16) and 255) in 1..254)
        assertTrue((edge and 255) in 1..254)
        assertTrue(pixels.all { (it ushr 24) == 255 })
    }

    @Test fun singlePixelAndTallImagesRetainColor() {
        for ((width, height) in listOf(1 to 1, 1 to 40, 40 to 1)) {
            val pixels = IntArray(width * height) { 0xFF568A32.toInt() }
            MusicBackdropSoftBlur.apply(pixels, width, height, 12)
            assertTrue(pixels.all { it == 0xFF568A32.toInt() })
        }
    }
}
