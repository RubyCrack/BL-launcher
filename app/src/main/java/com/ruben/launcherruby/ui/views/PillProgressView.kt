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
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class PillProgressView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = TRACK_COLOR
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = DEFAULT_PROGRESS_COLOR
    }

    private var _max = 100f
    private var _progress = 0f
    var progress: Int
        get() = _progress.toInt()
        set(value) {
            val next = value.toFloat().coerceIn(0f, _max)
            if (_progress == next) return
            _progress = next
            invalidate()
        }

    var max: Int
        get() = _max.toInt()
        set(value) {
            val next = value.toFloat().coerceAtLeast(1f)
            if (_max == next) return
            _max = next
            _progress = _progress.coerceIn(0f, _max)
            invalidate()
        }

    private val pathTrack = Path()
    private val drawPath = Path()
    private val pathMeasure = PathMeasure()
    private val bounds = RectF()

    init {
        val density = resources.displayMetrics.density
        trackPaint.strokeWidth = DEFAULT_STROKE_WIDTH_DP * density
        progressPaint.strokeWidth = DEFAULT_STROKE_WIDTH_DP * density
    }

    fun setProgressColor(color: Int) {
        if (progressPaint.color == color) return
        progressPaint.color = color
        invalidate()
    }

    fun setTrackColor(color: Int) {
        if (trackPaint.color == color) return
        trackPaint.color = color
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val strokeHalf = progressPaint.strokeWidth / 2f
        bounds.set(strokeHalf, strokeHalf, w - strokeHalf, h - strokeHalf)

        pathTrack.reset()
        val radius = bounds.height() / 2f
        pathTrack.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        pathMeasure.setPath(pathTrack, true)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(pathTrack, trackPaint)

        val fraction = if (_max > 0f) (_progress / _max).coerceIn(0f, 1f) else 0f
        if (fraction <= 0f) return

        drawPath.reset()
        pathMeasure.getSegment(0f, pathMeasure.length * fraction, drawPath, true)
        canvas.drawPath(drawPath, progressPaint)
    }

    companion object {
        private const val DEFAULT_STROKE_WIDTH_DP = 3.5f
        private const val TRACK_COLOR = 0x33FFFFFF
        private const val DEFAULT_PROGRESS_COLOR = 0xFF4CAF50.toInt()
    }
}
