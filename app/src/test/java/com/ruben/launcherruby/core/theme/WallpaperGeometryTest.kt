package com.ruben.launcherruby.core.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Geometría pura de preparación de wallpaper (Fase 1.2, visual-quality-1280x720). Sin Android,
 * corre en JVM como LocationFusionEngine. Verifica center-crop al aspect de pantalla, cap a las
 * dimensiones objetivo y la regla clave: NUNCA ampliar por encima de la fuente.
 */
class WallpaperGeometryTest {

    @Test fun fallbackDecodeHasABoundedPixelCountEvenForPanoramas() {
        val budget = 1280L * 720 * 4
        for ((w, h) in listOf(20000 to 2000, 2000 to 20000, 100000 to 1, Int.MAX_VALUE to Int.MAX_VALUE)) {
            val sample = WallpaperGeometry.sampleForPixelBudget(w, h)
            val pixels = ((w.toLong() + sample - 1) / sample) * ((h.toLong() + sample - 1) / sample)
            assertTrue(pixels <= budget)
            assertEquals(0, sample and (sample - 1))
        }
    }

    // Fuente del mismo aspect (16:9) y mayor que el objetivo → sin recorte, downscale a 1280x720.
    @Test
    fun sameAspectLargerSource_downscaledNoCrop() {
        val p = WallpaperGeometry.plan(2560, 1440, 1280, 720)
        assertEquals(0, p.srcLeft)
        assertEquals(0, p.srcTop)
        assertEquals(2560, p.srcWidth)
        assertEquals(1440, p.srcHeight)
        assertEquals(1280, p.outWidth)
        assertEquals(720, p.outHeight)
    }

    // Fuente más ancha (2:1) → recorte horizontal centrado a 16:9, luego downscale a 1280x720.
    @Test
    fun widerSource_centerCropsWidth() {
        val p = WallpaperGeometry.plan(2000, 1000, 1280, 720)
        assertEquals(1778, p.srcWidth)
        assertEquals(1000, p.srcHeight)
        assertEquals(111, p.srcLeft)   // (2000-1778)/2
        assertEquals(0, p.srcTop)
        assertEquals(1280, p.outWidth)
        assertEquals(720, p.outHeight)
    }

    // Fuente más alta y estrecha → recorte vertical centrado; el recorte (1000px) < objetivo (1280)
    // ⇒ NO se amplía: la salida conserva el tamaño del recorte.
    @Test
    fun tallerSource_centerCropsHeight_noUpscale() {
        val p = WallpaperGeometry.plan(1000, 2000, 1280, 720)
        assertEquals(1000, p.srcWidth)
        assertEquals(563, p.srcHeight)   // round(1000 / (1280/720))
        assertEquals(0, p.srcLeft)
        assertEquals(718, p.srcTop)      // (2000-563)/2
        assertEquals(1000, p.outWidth)   // sin upscaling
        assertEquals(563, p.outHeight)
    }

    // Fuente pequeña del mismo aspect → nunca se amplía (no se inventa detalle).
    @Test
    fun smallSource_neverUpscaled() {
        val p = WallpaperGeometry.plan(640, 360, 1280, 720)
        assertEquals(0, p.srcLeft)
        assertEquals(0, p.srcTop)
        assertEquals(640, p.srcWidth)
        assertEquals(360, p.srcHeight)
        assertEquals(640, p.outWidth)
        assertEquals(360, p.outHeight)
    }

    // El recorte siempre respeta el aspect del objetivo (tolerancia 1%).
    @Test
    fun cropMatchesTargetAspect() {
        val p = WallpaperGeometry.plan(3000, 1000, 1280, 720)
        val cropAspect = p.srcWidth.toDouble() / p.srcHeight
        val targetAspect = 1280.0 / 720.0
        assertTrue("cropAspect=$cropAspect target=$targetAspect", kotlin.math.abs(cropAspect - targetAspect) < targetAspect * 0.01)
    }

    // Dimensiones degeneradas no rompen ni devuelven cero.
    @Test
    fun degenerateDimensions_areSafe() {
        val p = WallpaperGeometry.plan(0, 0, 1280, 720)
        assertTrue(p.outWidth >= 1)
        assertTrue(p.outHeight >= 1)
        assertTrue(p.srcWidth >= 1)
        assertTrue(p.srcHeight >= 1)
    }

    @Test
    fun encodedOutputRequiresSuccessfulCompressionAndBytes() {
        assertTrue(WallpaperGeometry.isEncodedOutputValid(true, 1L))
        assertFalse(WallpaperGeometry.isEncodedOutputValid(false, 1L))
        assertFalse(WallpaperGeometry.isEncodedOutputValid(true, 0L))
        assertFalse(WallpaperGeometry.isEncodedOutputValid(false, 0L))
    }
}
