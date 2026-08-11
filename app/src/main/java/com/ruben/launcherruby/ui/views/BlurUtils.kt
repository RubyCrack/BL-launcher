@file:Suppress("DEPRECATION")
package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.renderscript.Allocation
import android.renderscript.Element
import android.renderscript.RenderScript
import android.renderscript.ScriptIntrinsicBlur
import android.util.Log

/**
 * BlurUtils — Creador de auras de alto rendimiento (Glassmorphism)
 * Usa RenderScript para Android 9.
 */
object BlurUtils {
    private val lock = Any()
    private val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

    private var rs: RenderScript? = null
    private var scriptBlur: ScriptIntrinsicBlur? = null
    private var allocIn: Allocation? = null
    private var allocOut: Allocation? = null
    private var cachedDownscaled: Bitmap? = null
    
    // Double-buffering para los bitmaps de salida y engañar a setImageBitmap
    private var outputIndex = 0
    private var outputBitmaps: Array<Bitmap>? = null

    /**
     * Libera el contexto RenderScript (memoria nativa + worker thread) y suelta los bitmaps
     * cacheados. Pensado para llamarse bajo presión de memoria (onTrimMemory) o cuando se
     * desactiva el fondo dinámico: el único consumidor. Se reconstruye perezosamente en la
     * próxima llamada a createGlassmorphismAura().
     *
     * NO recicla los outputBitmaps: uno puede estar mostrándose en un ImageView (reciclarlo
     * provocaría "trying to use a recycled bitmap"). Soltamos la referencia y deja que el GC
     * lo libere cuando el view deje de usarlo.
     */
    fun release() {
        synchronized(lock) {
            runCatching { allocIn?.destroy() }
            runCatching { allocOut?.destroy() }
            runCatching { scriptBlur?.destroy() }
            runCatching { rs?.destroy() }
            allocIn = null
            allocOut = null
            scriptBlur = null
            rs = null
            cachedDownscaled = null
            outputBitmaps = null
            outputIndex = 0
        }
    }

    fun createGlassmorphismAura(context: Context, original: Bitmap): Bitmap? {
        if (original.width == 0 || original.height == 0) return null

        synchronized(lock) {
            val downscaled = prepareDownscaled(original)
            try {
                return createSharedBlurredOutput(context, downscaled)
            } catch (e: Exception) {
                Log.w(TAG, "RenderScript blur failed; using unblurred fallback", e)
                return downscaled.copy(Bitmap.Config.ARGB_8888, false)
            }
        }
    }

    fun createMusicBackdrop(context: Context, original: Bitmap): Bitmap? {
        if (original.width == 0 || original.height == 0) return null

        synchronized(lock) {
            return try {
                val blurred = createSharedBlurredOutput(context, prepareDownscaled(original))
                val privateBackdrop = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(privateBackdrop)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.72f) })
                }
                canvas.drawBitmap(blurred, 0f, 0f, paint)
                canvas.drawColor(0x8F000000.toInt())
                privateBackdrop.copy(Bitmap.Config.ARGB_8888, false)
            } catch (e: Exception) {
                Log.w(TAG, "RenderScript blur failed; music backdrop unavailable", e)
                null
            }
        }
    }

    private fun prepareDownscaled(original: Bitmap): Bitmap {
        val downscaled = cachedDownscaled
            ?: Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also {
                cachedDownscaled = it
            }
        Canvas(downscaled).drawBitmap(original, null, RectF(0f, 0f, 64f, 64f), SCALE_PAINT)
        return downscaled
    }

    private fun createSharedBlurredOutput(context: Context, downscaled: Bitmap): Bitmap {
        val outputs = outputBitmaps
            ?: Array(2) { Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }.also {
                outputBitmaps = it
            }

        if (rs == null) {
            val renderScript = RenderScript.create(context.applicationContext)
            val blur = ScriptIntrinsicBlur.create(
                renderScript,
                Element.U8_4(renderScript)
            ).apply { setRadius(25f) }
            val input = Allocation.createFromBitmap(renderScript, downscaled)

            // allocOut evita que RenderScript escriba sobre un bitmap en uso por la UI.
            val output = Allocation.createTyped(renderScript, input.type)
            rs = renderScript
            scriptBlur = blur
            allocIn = input
            allocOut = output
        }

        outputIndex = (outputIndex + 1) % 2
        val currentOutput = outputs[outputIndex]
        allocIn?.copyFrom(downscaled)
        scriptBlur?.setInput(allocIn)
        scriptBlur?.forEach(allocOut)
        allocOut?.copyTo(currentOutput)
        return currentOutput
    }

    private const val TAG = "BlurUtils"
}
