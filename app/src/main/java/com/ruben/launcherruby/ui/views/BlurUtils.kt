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
import com.ruben.launcherruby.core.events.DispatcherProvider

/**
 * BlurUtils — Creador de auras de alto rendimiento (Glassmorphism)
 * Usa RenderScript para Android 9.
 */
object BlurUtils {
    private val lock = Any()
    private val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)
    internal val operationDispatcher = BlurOperationDispatcher(
        dispatcher = DispatcherProvider.default,
        release = ::releaseNow
    )

    private var rs: RenderScript? = null
    private var scriptBlur: ScriptIntrinsicBlur? = null
    private var allocIn: Allocation? = null
    private var allocOut: Allocation? = null
    private var cachedDownscaled: Bitmap? = null
    
    // Double-buffering para los bitmaps de salida y engañar a setImageBitmap
    private val auraBufferState = BlurAuraBufferState()
    private var outputBitmaps: Array<Bitmap>? = null

    /**
     * Solicita fuera de Main la liberacion del contexto RenderScript y de los bitmaps cacheados.
     * El dispatcher vive con el proceso y comparte una cola FIFO con todos los productores. La
     * liberacion queda detras del trabajo ya iniciado y delante de cualquier solicitud posterior.
     *
     * NO recicla los outputBitmaps: uno puede estar mostrándose en un ImageView (reciclarlo
     * provocaría "trying to use a recycled bitmap"). Soltamos la referencia y deja que el GC
     * lo libere cuando el view deje de usarlo.
     */
    fun releaseAsync() {
        operationDispatcher.requestRelease()
    }

    private fun releaseNow() {
        synchronized(lock) {
            releaseRenderScriptResources()
            cachedDownscaled = null
            outputBitmaps = null
            auraBufferState.reset()
        }
    }

    internal fun createGlassmorphismAura(context: Context, original: Bitmap): Bitmap? {
        if (original.width == 0 || original.height == 0) return null

        synchronized(lock) {
            val downscaled = prepareDownscaled(original)
            val outputs = auraOutputBuffers()
            try {
                return createGlassmorphismAuraOutput(context, downscaled, outputs)
            } catch (e: Exception) {
                Log.w(TAG, "RenderScript blur failed; using unblurred fallback", e)
                return downscaled.copy(Bitmap.Config.ARGB_8888, false)
            }
        }
    }

    internal fun markGlassmorphismAuraPresented(aura: Bitmap) {
        synchronized(lock) {
            val index = outputBitmaps?.indexOfFirst { it === aura } ?: -1
            if (index >= 0) auraBufferState.markPresented(index)
        }
    }

    internal fun createMusicBackdrop(context: Context, original: Bitmap): Bitmap? {
        if (original.width == 0 || original.height == 0) return null

        synchronized(lock) {
            return try {
                val downscaled = prepareDownscaled(original)
                ensureRenderScript(context, downscaled)
                renderBlur(downscaled)
                val blurredPrivate = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                checkNotNull(allocOut).copyTo(blurredPrivate)
                val privateBackdrop = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(privateBackdrop)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.85f) })
                }
                canvas.drawBitmap(blurredPrivate, 0f, 0f, paint)
                canvas.drawColor(0x66000000)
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

    private fun auraOutputBuffers(): Array<Bitmap> = outputBitmaps
            ?: Array(2) { Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) }.also {
                outputBitmaps = it
            }

    private fun createGlassmorphismAuraOutput(
        context: Context,
        downscaled: Bitmap,
        outputs: Array<Bitmap>
    ): Bitmap {
        ensureRenderScript(context, downscaled)

        val currentOutput = outputs[auraBufferState.nextCandidateIndex()]
        renderBlur(downscaled)
        checkNotNull(allocOut).copyTo(currentOutput)
        return currentOutput
    }

    private fun ensureRenderScript(context: Context, downscaled: Bitmap) {
        if (rs != null && scriptBlur != null && allocIn != null && allocOut != null) return
        releaseRenderScriptResources()

        var newRenderScript: RenderScript? = null
        var newBlur: ScriptIntrinsicBlur? = null
        var newInput: Allocation? = null
        var newOutput: Allocation? = null
        try {
            newRenderScript = RenderScript.create(context.applicationContext)
            newBlur = ScriptIntrinsicBlur.create(newRenderScript, Element.U8_4(newRenderScript))
                .apply { setRadius(25f) }
            newInput = Allocation.createFromBitmap(newRenderScript, downscaled)
            newOutput = Allocation.createTyped(newRenderScript, newInput.type)
            rs = newRenderScript
            scriptBlur = newBlur
            allocIn = newInput
            allocOut = newOutput
        } catch (e: Exception) {
            runCatching { newOutput?.destroy() }
            runCatching { newInput?.destroy() }
            runCatching { newBlur?.destroy() }
            runCatching { newRenderScript?.destroy() }
            throw e
        }
    }

    private fun renderBlur(downscaled: Bitmap) {
        val input = checkNotNull(allocIn)
        val blur = checkNotNull(scriptBlur)
        val output = checkNotNull(allocOut)
        input.copyFrom(downscaled)
        blur.setInput(input)
        blur.forEach(output)
    }

    private fun releaseRenderScriptResources() {
        runCatching { allocIn?.destroy() }
        runCatching { allocOut?.destroy() }
        runCatching { scriptBlur?.destroy() }
        runCatching { rs?.destroy() }
        allocIn = null
        allocOut = null
        scriptBlur = null
        rs = null
    }

    private const val TAG = "BlurUtils"
}
