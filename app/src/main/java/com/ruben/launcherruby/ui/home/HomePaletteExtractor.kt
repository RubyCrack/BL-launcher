package com.ruben.launcherruby.ui.home

import android.graphics.Bitmap
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.palette.graphics.Palette
import com.ruben.launcherruby.utils.ThemeManager

object HomePaletteExtractor {
    data class Result(val vibrant: Int, val dimmed: Int, val led: Int?)

    fun extract(bitmap: Bitmap): Result? =
        runCatching {
            val sample = bitmap.scale(PALETTE_SAMPLE_SIZE, PALETTE_SAMPLE_SIZE, false)
            try {
                val palette = Palette.from(sample).generate()
                val vibrant = palette.getVibrantColor(DEFAULT_PALETTE_COLOR)
                Result(
                    vibrant = vibrant,
                    dimmed = ThemeManager.dimColor(vibrant, PALETTE_DIM_FACTOR),
                    led = palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb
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
