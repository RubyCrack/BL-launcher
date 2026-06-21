package com.ruben.launcherruby.core.common

import kotlin.math.roundToInt

/**
 * Geometría pura para preparar un wallpaper/splash al framebuffer (Fase 1.2,
 * docs/superpowers/specs/2026-06-21-visual-quality-1280x720-design.md).
 *
 * Sin tipos Android → se prueba en JVM plano (igual que LocationFusionEngine). Calcula el recorte
 * center-crop de la fuente al aspect del objetivo y el tamaño de salida, con dos reglas:
 *  - el recorte respeta el aspect del objetivo (no se deforma la imagen),
 *  - NUNCA se amplía por encima de la fuente (una foto pequeña no recupera detalle inexistente).
 *
 * El llamador Android pasa dimensiones (de fuente y objetivo) ya en el espacio que va a decodificar
 * (p. ej. tras inSampleSize), y aplica el plan con un Canvas src→dst.
 */
object WallpaperGeometry {

    fun isEncodedOutputValid(compressSucceeded: Boolean, lengthBytes: Long): Boolean =
        compressSucceeded && lengthBytes > 0L

    data class CropPlan(
        val srcLeft: Int,
        val srcTop: Int,
        val srcWidth: Int,
        val srcHeight: Int,
        val outWidth: Int,
        val outHeight: Int
    )

    fun plan(srcW: Int, srcH: Int, targetW: Int, targetH: Int): CropPlan {
        val sw = srcW.coerceAtLeast(1)
        val sh = srcH.coerceAtLeast(1)
        val tw = targetW.coerceAtLeast(1)
        val th = targetH.coerceAtLeast(1)

        val srcAspect = sw.toDouble() / sh
        val targetAspect = tw.toDouble() / th

        // Center-crop: si la fuente es más ancha que el objetivo recortamos a lo ancho; si es igual
        // o más estrecha, recortamos a lo alto. El recorte queda con el aspect del objetivo.
        val cropW: Int
        val cropH: Int
        if (srcAspect > targetAspect) {
            cropH = sh
            cropW = (sh * targetAspect).roundToInt().coerceIn(1, sw)
        } else {
            cropW = sw
            cropH = (sw / targetAspect).roundToInt().coerceIn(1, sh)
        }
        val srcLeft = ((sw - cropW) / 2).coerceAtLeast(0)
        val srcTop = ((sh - cropH) / 2).coerceAtLeast(0)

        // Escala hacia el objetivo sin pasar de 1.0 (sin upscaling). El recorte ya tiene el aspect
        // del objetivo, así que el factor en una dimensión vale para ambas.
        val scale = (tw.toDouble() / cropW).coerceAtMost(1.0)
        val outW = (cropW * scale).roundToInt().coerceAtLeast(1)
        val outH = (cropH * scale).roundToInt().coerceAtLeast(1)

        return CropPlan(srcLeft, srcTop, cropW, cropH, outW, outH)
    }
}
