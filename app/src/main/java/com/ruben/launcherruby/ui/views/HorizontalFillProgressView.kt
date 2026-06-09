package com.ruben.launcherruby.ui.views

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
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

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

    private var maxValue = 100f
    private var progressValue = 0f
    private var radius = 0f
    private var baseColor = DEFAULT_PROGRESS_COLOR

    var max: Int
        get() = maxValue.toInt()
        set(value) {
            val next = value.toFloat().coerceAtLeast(1f)
            if (maxValue == next) return
            maxValue = next
            progressValue = progressValue.coerceIn(0f, maxValue)
            invalidate()
        }

    var progress: Int
        get() = progressValue.toInt()
        set(value) {
            val next = value.toFloat().coerceIn(0f, maxValue)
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
        val inset = resources.displayMetrics.density
        bounds.set(inset, inset, w - inset, h - inset)
        radius = bounds.height() / 2f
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

        val fraction = (progressValue / maxValue).coerceIn(0f, 1f)
        if (fraction <= 0f) return

        progressBounds.set(bounds)
        progressBounds.right = bounds.left + bounds.width() * fraction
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
    }

    companion object {
        private const val TRACK_COLOR = 0x33FFFFFF
        private const val SHINE_COLOR = 0x40FFFFFF
        private const val DEFAULT_PROGRESS_COLOR = 0xFF4CAF50.toInt()
    }
}
