package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.palette.graphics.Palette
import com.ruben.launcherruby.core.theme.ThemeManager

object HomePaletteExtractor {
    data class Result(
        val vibrant: Int,
        val dimmed: Int,
        val led: Int?,
        val dominantColor: Int? = null,
        val vibrantSwatchColor: Int? = null
    )

    fun extract(bitmap: Bitmap): Result? =
        runCatching {
            val sample = bitmap.scale(PALETTE_SAMPLE_SIZE, PALETTE_SAMPLE_SIZE, false)
            try {
                val palette = Palette.from(sample).generate()
                val rawVibrant = palette.getVibrantColor(DEFAULT_PALETTE_COLOR)
                // WOW Factor: Asegurar que la barra de progreso brille y se distinga del fondo
                val vibrant = ThemeManager.ensureMinimumLuminance(rawVibrant, 0.4)
                Result(
                    vibrant = vibrant,
                    dimmed = ThemeManager.dimColor(vibrant, PALETTE_DIM_FACTOR),
                    led = palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb,
                    dominantColor = palette.dominantSwatch?.rgb,
                    vibrantSwatchColor = palette.vibrantSwatch?.rgb
                )
            } finally {
                if (sample !== bitmap) {
                    sample.recycle()
                }
            }
        }.getOrNull()

    private const val PALETTE_SAMPLE_SIZE = 64
    private const val PALETTE_DIM_FACTOR = 0.4f
    private val DEFAULT_PALETTE_COLOR = "#1A1A2E".toColorInt()
}
