package com.ruben.launcherruby.ui.views

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.Log
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropGeometry
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropRenderingPolicy
import kotlin.math.roundToInt

/** Bounded, one-shot music artwork rendering serialized with the existing backdrop FIFO. */
object BlurUtils {
    private val copyImmutableOutput: (Bitmap) -> Bitmap? = { it.copy(Bitmap.Config.ARGB_8888, false) }
    internal val operationDispatcher = BlurOperationDispatcher(
        dispatcher = DispatcherProvider.artwork
    )

    internal fun createMusicBackdrop(
        original: Bitmap,
        geometry: HomeMusicBackdropGeometry,
        copyOutput: (Bitmap) -> Bitmap? = copyImmutableOutput
    ): Bitmap? {
        if (
            original.width <= 0 || original.height <= 0 ||
            geometry.viewportWidth <= 0 || geometry.viewportHeight <= 0
        ) {
            return null
        }

        var mutableOutput: Bitmap? = null
        return try {
            val size = HomeMusicBackdropRenderingPolicy.outputSize(
                geometry.viewportWidth,
                geometry.viewportHeight
            )
            val renderingBitmap = Bitmap.createBitmap(
                size.width,
                size.height,
                Bitmap.Config.ARGB_8888
            ).also { mutableOutput = it }

            val crop = HomeMusicBackdropRenderingPolicy.centerCrop(
                original.width,
                original.height,
                size.width,
                size.height
            )
            val cropLeft = (crop.left * original.width).roundToInt().coerceIn(0, original.width - 1)
            val cropTop = (crop.top * original.height).roundToInt().coerceIn(0, original.height - 1)
            val sourceRect = Rect(
                cropLeft,
                cropTop,
                (crop.right * original.width).roundToInt().coerceIn(cropLeft + 1, original.width),
                (crop.bottom * original.height).roundToInt().coerceIn(cropTop + 1, original.height)
            )
            val bounds = Rect(0, 0, size.width, size.height)
            val canvas = Canvas(renderingBitmap)
            canvas.drawColor(BACKDROP_BASE_COLOR)
            canvas.drawBitmap(original, sourceRect, bounds, ARTWORK_PAINT)
            // Bound every channel to 76, including white artwork under moving metadata/controls.
            canvas.drawColor(SCRIM_COLOR)
            drawScrim(canvas, size.width.toFloat(), size.height.toFloat(), geometry)

            copyOutput(renderingBitmap)
        } catch (error: OutOfMemoryError) {
            Log.w(TAG, "Not enough memory for music artwork backdrop", error)
            null
        } catch (error: Exception) {
            Log.w(TAG, "Music artwork backdrop rendering failed", error)
            null
        } finally {
            mutableOutput?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun drawScrim(canvas: Canvas, width: Float, height: Float, geometry: HomeMusicBackdropGeometry) {
        val edgeColor = (HomeMusicBackdropRenderingPolicy.edgeFadeAlpha(geometry.profile) shl 24) or
            CLEAR_BACKDROP_COLOR
        vignetteColors[2] = edgeColor
        vignetteStops[1] = HomeMusicBackdropRenderingPolicy.vignetteCenterStop(geometry.profile)
        vignetteMatrix.setScale(width * 0.5f, height * 0.5f)
        vignetteMatrix.postTranslate(width * 0.5f, height * 0.5f)
        // One broad ellipse avoids the rectangular window formed by intersecting edge strips.
        val shade = RadialGradient(0f, 0f, 1f, vignetteColors, vignetteStops, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(vignetteMatrix)
        }
        SCRIM_PAINT.shader = shade
        canvas.drawRect(0f, 0f, width, height, SCRIM_PAINT)
        SCRIM_PAINT.shader = null
    }

    private const val TAG = "BlurUtils"
    private const val BACKDROP_BASE_COLOR = 0xFF0D0D0D.toInt()
    private const val CLEAR_BACKDROP_COLOR = BACKDROP_BASE_COLOR and 0x00FFFFFF
    private const val SCRIM_COLOR = HomeMusicBackdropRenderingPolicy.MIN_SCRIM_ALPHA shl 24
    private val ARTWORK_PAINT = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.92f) })
    }
    private val SCRIM_PAINT = Paint(Paint.DITHER_FLAG)
    private val vignetteMatrix = Matrix()
    private val vignetteColors = intArrayOf(CLEAR_BACKDROP_COLOR, CLEAR_BACKDROP_COLOR, 0)
    private val vignetteStops = floatArrayOf(0f, 0.5f, 1f)
}
