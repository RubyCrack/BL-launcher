package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.ruben.launcherruby.core.theme.ThemeManager

class HorizontalFillProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = TRACK_COLOR
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = DEFAULT_PROGRESS_COLOR
    }

    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = SHINE_COLOR
    }

    private val bounds = RectF()
    private val progressBounds = RectF()
    private val shineBounds = RectF()
    private val trackPath = Path()

    private var maxValue = 100
    private var progressValue = 0
    private var radius = 0f
    private var baseColor = DEFAULT_PROGRESS_COLOR

    var max: Int
        get() = maxValue
        set(value) {
            val next = value.coerceAtLeast(1)
            if (maxValue == next) return
            maxValue = next
            progressValue = progressValue.coerceIn(0, maxValue)
            invalidate()
        }

    var progress: Int
        get() = progressValue
        set(value) {
            val next = value.coerceIn(0, maxValue)
            if (progressValue == next) return
            progressValue = next
            invalidate()
        }

    fun setProgressColor(color: Int) {
        if (baseColor == color) return
        baseColor = color
        progressPaint.color = color
        rebuildShader()
        invalidate()
    }

    fun setTrackColor(color: Int) {
        if (trackPaint.color == color) return
        trackPaint.color = color
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) {
            bounds.setEmpty()
            trackPath.rewind()
            radius = 0f
            return
        }
        val inset = resources.displayMetrics.density
        val left = paddingLeft + inset
        val top = paddingTop + inset
        val right = w - paddingRight - inset
        val bottom = h - paddingBottom - inset
        if (right <= left || bottom <= top) {
            bounds.setEmpty()
            trackPath.rewind()
            radius = 0f
            return
        }
        bounds.set(left, top, right, bottom)
        radius = bounds.height() / 2f
        trackPath.rewind()
        trackPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        rebuildShader()
    }

    private fun rebuildShader() {
        if (bounds.width() <= 0f) return
        val dimColor = ThemeManager.dimColor(baseColor, 0.4f)
        val shader = LinearGradient(
            bounds.left, 0f, bounds.right, 0f,
            intArrayOf(dimColor, baseColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        progressPaint.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) return

        canvas.drawRoundRect(bounds, radius, radius, trackPaint)

        val fraction = (progressValue.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
        if (fraction <= 0f) return

        progressBounds.set(bounds)
        progressBounds.right = bounds.left + bounds.width() * fraction

        val saveCount = canvas.save()
        canvas.clipPath(trackPath)
        canvas.drawRoundRect(progressBounds, radius, radius, progressPaint)

        if (progressBounds.width() > radius * 2f) {
            shineBounds.set(
                progressBounds.left + radius,
                progressBounds.top + bounds.height() * 0.18f,
                progressBounds.right - radius * 0.4f,
                progressBounds.top + bounds.height() * 0.42f
            )
            canvas.drawRoundRect(shineBounds, shineBounds.height() / 2f, shineBounds.height() / 2f, shinePaint)
        }
        canvas.restoreToCount(saveCount)
    }

    companion object {
        private const val TRACK_COLOR = 0x33FFFFFF
        private const val SHINE_COLOR = 0x40FFFFFF
        private const val DEFAULT_PROGRESS_COLOR = 0xFF4CAF50.toInt()
    }
}
