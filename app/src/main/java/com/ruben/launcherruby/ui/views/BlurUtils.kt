@file:Suppress("DEPRECATION")
package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.renderscript.Allocation
import android.renderscript.Element
import android.renderscript.RenderScript
import android.renderscript.ScriptIntrinsicBlur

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
            if (cachedDownscaled == null) {
                cachedDownscaled = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            }
            if (outputBitmaps == null) {
                outputBitmaps = Array(2) { Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }
            }

            val downscaled = cachedDownscaled!!
            val canvas = Canvas(downscaled)
            canvas.drawBitmap(original, null, RectF(0f, 0f, 64f, 64f), SCALE_PAINT)

            try {
                if (rs == null) {
                    rs = RenderScript.create(context.applicationContext)
                    scriptBlur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs))
                    scriptBlur?.setRadius(25f)
                    allocIn = Allocation.createFromBitmap(rs, downscaled)
                    
                    // allocOut se crea con el mismo tipo/dimensiones que allocIn, pero NO asociado
                    // a un bitmap, lo que previene que scriptBlur contamine el búfer en uso por la UI.
                    allocOut = Allocation.createTyped(rs, allocIn!!.type)
                }

                // Alternar buffer de salida
                outputIndex = (outputIndex + 1) % 2
                val currentOutput = outputBitmaps!![outputIndex]

                allocIn?.copyFrom(downscaled)
                scriptBlur?.setInput(allocIn)
                scriptBlur?.forEach(allocOut)
                
                // Copiar el resultado procesado al buffer actual
                allocOut?.copyTo(currentOutput)
                
                return currentOutput
            } catch (e: Exception) {
                e.printStackTrace()
                return downscaled.copy(Bitmap.Config.ARGB_8888, false)
            }
        }
    }
}
