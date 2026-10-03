package com.ruben.launcherruby.ui.views

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.widget.AppCompatImageButton
import kotlin.math.abs
import kotlin.math.sin

/**
 * Mini-Ecualizador animado para la fuente de audio en cabecera de música.
 * Muestra 3 barras con extremos redondeados que oscilan a 30 FPS cuando se
 * está reproduciendo música y se posan en reposo estático al pausar, sin callbacks periódicos.
 */
class MiniEqualizerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val barRect = RectF()

    private val density = resources.displayMetrics.density
    private val barWidth = 3.5f * density
    private val barSpacing = 3.5f * density
    private val minBarHeight = 4f * density
    private val maxBarHeight = 20f * density

    // Alturas actuales para interpolación suave (lerp)
    private val currentHeights = floatArrayOf(minBarHeight + 2f * density, minBarHeight + 7f * density, minBarHeight + 4f * density)
    private val restingHeights = floatArrayOf(minBarHeight + 2f * density, minBarHeight + 7f * density, minBarHeight + 4f * density)

    private var isPlaying = false
    private var lastFrameTime = 0L
    private var frameIntervalMs: Long? = null
    private var frameScheduled = false
    private val frameRunnable = Runnable {
        frameScheduled = false
        if (canAnimate()) invalidate()
    }

    /** null freezes the indicator without changing its playback state. */
    fun setAnimationBudget(intervalMs: Long?) {
        val next = intervalMs?.coerceAtLeast(FRAME_INTERVAL_MS)
        if (frameIntervalMs == next) return
        frameIntervalMs = next
        syncAnimation()
    }

    private fun canAnimate(): Boolean = frameIntervalMs != null &&
        isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun cancelFrame() {
        removeCallbacks(frameRunnable)
        frameScheduled = false
    }

    private fun syncAnimation() {
        cancelFrame()
        lastFrameTime = 0L
        if (!canAnimate()) restingHeights.copyInto(currentHeights)
        invalidate()
    }

    private fun scheduleFrame() {
        if (frameScheduled || !canAnimate()) return
        frameScheduled = true
        postDelayed(frameRunnable, frameIntervalMs ?: return)
    }

    init {
        updatePaintColor()
    }

    fun setPlaying(playing: Boolean) {
        if (this.isPlaying == playing) return
        this.isPlaying = playing
        lastFrameTime = SystemClock.uptimeMillis()
        syncAnimation()
    }

    override fun setImageTintList(tint: ColorStateList?) {
        super.setImageTintList(tint)
        updatePaintColor()
        invalidate()
    }

    private fun updatePaintColor() {
        val paint = barPaint ?: return
        val tintList = imageTintList
        paint.color = if (tintList != null) {
            tintList.getColorForState(drawableState, DEFAULT_COLOR)
        } else {
            DEFAULT_COLOR
        }
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        updatePaintColor()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameTime > 0L) ((now - lastFrameTime).coerceIn(1L, 50L) / 1000f) else 0.016f
        lastFrameTime = now

        val animate = canAnimate()
        if (!animate) restingHeights.copyInto(currentHeights)
        val t = now / 1000.0

        var needsAnotherFrame = false
        val lerpFactor = (dt * 14f).coerceIn(0.05f, 0.5f)

        for (i in 0 until BAR_COUNT) {
            val targetHeight = if (animate && isPlaying) {
                val wave = sin(t * FREQUENCIES[i] + PHASES[i]).toFloat() * 0.5f + 0.5f
                minBarHeight + (maxBarHeight - minBarHeight) * wave
            } else {
                restingHeights[i]
            }

            currentHeights[i] += (targetHeight - currentHeights[i]) * lerpFactor

            if (animate && (isPlaying || abs(currentHeights[i] - restingHeights[i]) > 0.3f * density)) {
                needsAnotherFrame = true
            }
        }

        val totalWidth = BAR_COUNT * barWidth + (BAR_COUNT - 1) * barSpacing
        val startX = (width - totalWidth) / 2f
        val centerY = height / 2f

        val cornerRadius = barWidth / 2f

        for (i in 0 until BAR_COUNT) {
            val x = startX + i * (barWidth + barSpacing)
            val h = currentHeights[i]
            val yTop = centerY - h / 2f
            val yBottom = centerY + h / 2f
            barRect.set(x, yTop, x + barWidth, yBottom)
            canvas.drawRoundRect(barRect, cornerRadius, cornerRadius, barPaint)
        }

        if (needsAnotherFrame) scheduleFrame() else cancelFrame()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimation()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) syncAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncAnimation()
    }

    override fun onDetachedFromWindow() {
        cancelFrame()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val BAR_COUNT = 3
        private val FREQUENCIES = doubleArrayOf(6.2, 9.4, 7.3)
        private val PHASES = doubleArrayOf(0.0, 1.8, 3.6)
        private const val FRAME_INTERVAL_MS = 33L
        private const val DEFAULT_COLOR = 0xFF4CAF50.toInt()
    }
}
