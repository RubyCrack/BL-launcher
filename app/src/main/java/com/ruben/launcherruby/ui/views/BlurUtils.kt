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
    private val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

    fun createGlassmorphismAura(context: Context, original: Bitmap): Bitmap? {
        if (original.width == 0 || original.height == 0) return null

        // 1. Downscale agresivo a 64x64 en ARGB_8888 para potenciar el blur y arreglar
        // el problema de RenderScript con formatos RGB_565.
        val downscaled = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(downscaled)
        canvas.drawBitmap(original, null, RectF(0f, 0f, 64f, 64f), SCALE_PAINT)

        // 2. Aplicar blur máximo de RenderScript
        val outputBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        var rs: RenderScript? = null
        try {
            rs = RenderScript.create(context)
            val tmpIn = Allocation.createFromBitmap(rs, downscaled)
            val tmpOut = Allocation.createFromBitmap(rs, outputBitmap)
            val theIntrinsic = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs))
            theIntrinsic.setRadius(25f)
            theIntrinsic.setInput(tmpIn)
            theIntrinsic.forEach(tmpOut)
            tmpOut.copyTo(outputBitmap)
        } catch (e: Exception) {
            e.printStackTrace()
            return downscaled // Fallback: 64x64 estirado ya parece un blur
        } finally {
            rs?.destroy()
        }
        
        return outputBitmap
    }
}
