package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.Log
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropFade
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropGeometry
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropRenderingPolicy
import kotlin.math.roundToInt

/** Bounded, one-shot music artwork rendering serialized with the existing backdrop FIFO. */
object BlurUtils {
    private val lock = Any()
    internal val operationDispatcher = BlurOperationDispatcher(
        dispatcher = DispatcherProvider.default,
        release = ::releaseNow
    )

    /** Keeps release requests ordered after any active renderer, even though it owns no cache now. */
    fun releaseAsync() {
        operationDispatcher.requestRelease()
    }

    private fun releaseNow() = synchronized(lock) {
        // Rendered outputs are exclusively owned by HomeMusicBackdropController.
    }

    @Suppress("UNUSED_PARAMETER")
    internal fun createMusicBackdrop(
        context: Context,
        original: Bitmap,
        geometry: HomeMusicBackdropGeometry
    ): Bitmap? {
        if (
            original.width <= 0 || original.height <= 0 ||
            geometry.viewportWidth <= 0 || geometry.viewportHeight <= 0
        ) {
            return null
        }

        synchronized(lock) {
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
                val artworkPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.92f) })
                }
                canvas.drawBitmap(original, sourceRect, bounds, artworkPaint)
                drawScrim(canvas, size.width, size.height, geometry)

                val immutableOutput = renderingBitmap.copy(Bitmap.Config.ARGB_8888, false)
                renderingBitmap.recycle()
                mutableOutput = null
                immutableOutput
            } catch (error: Exception) {
                mutableOutput?.let { if (!it.isRecycled) it.recycle() }
                Log.w(TAG, "Music artwork backdrop rendering failed", error)
                null
            }
        }
    }

    private fun drawScrim(
        canvas: Canvas,
        width: Int,
        height: Int,
        geometry: HomeMusicBackdropGeometry
    ) {
        val scaleX = width / geometry.viewportWidth.toFloat()
        val scaleY = height / geometry.viewportHeight.toFloat()
        geometry.horizontalFade?.let { fade ->
            drawFade(
                canvas, width, height,
                fade.startPx * scaleX, 0f,
                fade.endPx * scaleX, 0f
            )
        }
        geometry.bottomFade?.let { fade ->
            drawVerticalFade(canvas, width, height, fade, scaleY)
        }
        geometry.headerFade?.let { fade ->
            drawVerticalFade(canvas, width, height, fade, scaleY, colors = FADE_OUT_COLORS)
        }
        geometry.lowerFade?.let { fade ->
            drawVerticalFade(canvas, width, height, fade, scaleY)
        }
    }

    private fun drawVerticalFade(
        canvas: Canvas,
        width: Int,
        height: Int,
        fade: HomeMusicBackdropFade,
        scaleY: Float,
        colors: IntArray = FADE_COLORS
    ) {
        drawFade(
            canvas, width, height,
            0f, fade.startPx * scaleY,
            0f, fade.endPx * scaleY,
            colors
        )
    }

    private fun drawFade(
        canvas: Canvas,
        width: Int,
        height: Int,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        colors: IntArray = FADE_COLORS
    ) {
        val paint = Paint().apply {
            shader = LinearGradient(
                startX,
                startY,
                endX,
                endY,
                colors,
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
    }

    private const val TAG = "BlurUtils"
    private const val BACKDROP_BASE_COLOR = 0xFF0D0D0D.toInt()
    private const val SCRIM_COLOR = 0xB3000000.toInt()
    private val FADE_OUT_COLORS = intArrayOf(SCRIM_COLOR, 0x00000000)
    private val FADE_COLORS = intArrayOf(0x00000000, SCRIM_COLOR)
}
