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
import androidx.core.graphics.ColorUtils
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.common.MusicFrameCadence
import kotlin.math.sin

/**
 * Mini-Ecualizador animado para la fuente de audio en cabecera de música.
 * Muestra 3 barras con extremos redondeados que oscilan hasta 30 FPS cuando se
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
    private val barWidth = 4.2f * density
    private val barSpacing = 3.8f * density
    private val minBarHeight = 10f * density
    private val maxBarHeight = 22f * density

    // Alturas actuales para interpolación suave (lerp)
    private val currentHeights = floatArrayOf(5f * density, 8f * density, 5f * density)
    private val restingHeights = floatArrayOf(5f * density, 8f * density, 5f * density)

    private val playingStaticHeights = floatArrayOf(12f * density, 20f * density, 14f * density)
    private val surfaceColor = ContextCompat.getColor(context, R.color.classic_card)
    private val pausedColor = ContextCompat.getColor(context, R.color.classic_text_secondary)
    private val frameRect = RectF()
    private val frameFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val frameStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.75f * density
    }
    private val frameCornerRadius = 10f * density
    private var isPlaying = false
    private var playbackMotionAllowed = true
    private var lastFrameTime = 0L
    private var frameIntervalMs: Long? = null
    private var followsVinyl = false
    private var frameScheduled = false
    private var renderingVisible = false
    private val frameRunnable = Runnable {
        frameScheduled = false
        if (canAnimate()) advanceHeights() else applyStaticHeights()
        invalidate()
    }

    /** null freezes the indicator without changing its playback state. */
    fun setAnimationBudget(intervalMs: Long?, followVinyl: Boolean = false) {
        val next = intervalMs?.coerceAtLeast(FRAME_INTERVAL_MS)
        if (frameIntervalMs == next && followsVinyl == followVinyl) return
        frameIntervalMs = next
        followsVinyl = followVinyl
        syncAnimation()
    }

    internal fun advanceWithVinyl() {
        if (!followsVinyl || !canAnimate()) return
        advanceHeights()
        invalidate()
    }

    private fun canAnimate(): Boolean = isPlaying && playbackMotionAllowed && frameIntervalMs != null &&
        renderingVisible &&
        android.animation.ValueAnimator.areAnimatorsEnabled() &&
        com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake

    private fun cancelFrame() {
        removeCallbacks(frameRunnable)
        frameScheduled = false
    }

    private fun syncAnimation() {
        cancelFrame()
        lastFrameTime = 0L
        if (!canAnimate()) applyStaticHeights()
        if (renderingVisible) invalidate()
    }

    private fun syncRenderingVisibility(windowVisibility: Int = this.windowVisibility) {
        renderingVisible = isAttachedToWindow && windowVisibility == VISIBLE && isShown
        syncAnimation()
    }

    private fun staticHeights() = if (isPlaying) playingStaticHeights else restingHeights

    private fun applyStaticHeights() {
        val target = staticHeights()
        if (!currentHeights.contentEquals(target)) target.copyInto(currentHeights)
    }

    private fun scheduleFrame() {
        if (followsVinyl || frameScheduled || !canAnimate()) return
        val interval = frameIntervalMs ?: return
        frameScheduled = true
        val delay = if (interval >= MusicFrameCadence.FOREGROUND_INTERVAL_MS) MusicFrameCadence.delayMs(interval)
            else interval
        postOnAnimationDelayed(frameRunnable, delay)
    }

    private fun advanceHeights() {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameTime > 0L) (now - lastFrameTime).coerceIn(1L, 50L) / 1000f else 0.016f
        lastFrameTime = now
        val seconds = now / 1000.0
        val lerpFactor = (dt * 14f).coerceIn(0.05f, 0.5f)
        for (i in 0 until BAR_COUNT) {
            val wave = sin(seconds * FREQUENCIES[i] + PHASES[i]).toFloat() * 0.5f + 0.5f
            val targetHeight = minBarHeight + (maxBarHeight - minBarHeight) * wave
            currentHeights[i] += (targetHeight - currentHeights[i]) * lerpFactor
        }
    }

    init {
        updatePaintColor()
        updateAccessibilityDescription()
    }

    fun setPlaying(playing: Boolean, animate: Boolean = true) {
        if (this.isPlaying == playing && playbackMotionAllowed == animate) return
        this.isPlaying = playing
        playbackMotionAllowed = animate
        updatePaintColor()
        updateAccessibilityDescription()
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
        val accent = tintList?.getColorForState(drawableState, DEFAULT_COLOR) ?: DEFAULT_COLOR
        paint.color = readableColor(if (isPlaying) accent else pausedColor)
        val stroke = frameStrokePaint ?: return
        stroke.color = ColorUtils.blendARGB(surfaceColor, paint.color, if (isPressed) 0.55f else 0.30f)
    }

    // Configuration/state work only: never adjust colors inside the draw loop.
    private fun readableColor(color: Int): Int {
        val opaque = ColorUtils.setAlphaComponent(color, 255)
        if (ColorUtils.calculateContrast(opaque, surfaceColor) >= 4.5) return opaque
        for (step in 1..20) {
            val candidate = ColorUtils.blendARGB(opaque, android.graphics.Color.WHITE, step / 20f)
            if (ColorUtils.calculateContrast(candidate, surfaceColor) >= 4.5) return candidate
        }
        return android.graphics.Color.WHITE
    }

    private fun updateAccessibilityDescription() {
        contentDescription = context.getString(if (isPlaying) R.string.music_source_playing
            else R.string.music_source_paused)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        updatePaintColor()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = minOf(36f * density, w.toFloat(), h.toFloat())
        frameRect.set((w - size) / 2f, (h - size) / 2f, (w + size) / 2f, (h + size) / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        // An opaque local surface makes contrast independent of artwork or gradient colors.
        canvas.drawRoundRect(frameRect, frameCornerRadius, frameCornerRadius, frameFillPaint)
        canvas.drawRoundRect(frameRect, frameCornerRadius, frameCornerRadius, frameStrokePaint)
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

        scheduleFrame()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncRenderingVisibility()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) syncRenderingVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncRenderingVisibility(visibility)
    }

    override fun onDetachedFromWindow() {
        renderingVisible = false
        cancelFrame()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val BAR_COUNT = 3
        private val FREQUENCIES = doubleArrayOf(3.2, 4.4, 3.8)
        private val PHASES = doubleArrayOf(0.0, 1.8, 3.6)
        private const val FRAME_INTERVAL_MS = com.ruben.launcherruby.core.thermal.ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
        private const val DEFAULT_COLOR = 0xFF4CAF50.toInt()
    }
}
