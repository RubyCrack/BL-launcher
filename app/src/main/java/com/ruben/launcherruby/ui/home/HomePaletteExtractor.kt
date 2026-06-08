package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.graphics.Bitmap
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.palette.graphics.Palette
import com.ruben.launcherruby.features.theme.ThemeManager

object HomePaletteExtractor {
    data class Result(val vibrant: Int, val dimmed: Int, val led: Int?)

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
