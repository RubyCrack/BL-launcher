package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.theme.ThemeManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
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
    private var pathDirty = true
    private var baseColor = DEFAULT_PROGRESS_COLOR

    var progress: Int
        get() = _progress.toInt()
        set(value) {
            val next = value.toFloat().coerceIn(0f, _max)
            if (_progress == next) return
            _progress = next
            pathDirty = true
            invalidate()
        }

    var max: Int
        get() = _max.toInt()
        set(value) {
            val next = value.toFloat().coerceAtLeast(1f)
            if (_max == next) return
            _max = next
            _progress = _progress.coerceIn(0f, _max)
            pathDirty = true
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

    fun setStrokeWidthDp(widthDp: Float) {
        val target = widthDp * resources.displayMetrics.density
        if (progressPaint.strokeWidth == target) return
        trackPaint.strokeWidth = target
        progressPaint.strokeWidth = target
        if (width > 0 && height > 0) {
            val strokeHalf = target / 2f
            bounds.set(strokeHalf, strokeHalf, width - strokeHalf, height - strokeHalf)
            pathTrack.reset()
            val radius = bounds.height() / 2f
            pathTrack.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            pathMeasure.setPath(pathTrack, true)
            pathDirty = true
            rebuildShader()
        }
        invalidate()
    }

    /** Only the outline is a seek target so the transport buttons remain directly tappable. */
    fun isTrackHit(x: Float, y: Float): Boolean {
        val tolerance = resources.displayMetrics.density * TRACK_TOUCH_TOLERANCE_DP
        if (x < bounds.left - tolerance || x > bounds.right + tolerance ||
            y < bounds.top - tolerance || y > bounds.bottom + tolerance
        ) {
            return false
        }
        val inset = progressPaint.strokeWidth / 2f + tolerance
        return x <= bounds.left + inset || x >= bounds.right - inset ||
            y <= bounds.top + inset || y >= bounds.bottom - inset
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !isTrackHit(event.x, event.y)) {
            return false
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val strokeHalf = progressPaint.strokeWidth / 2f
        bounds.set(strokeHalf, strokeHalf, w - strokeHalf, h - strokeHalf)

        pathTrack.reset()
        val radius = bounds.height() / 2f
        pathTrack.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        pathMeasure.setPath(pathTrack, true)
        pathDirty = true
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

    private fun rebuildProgressPath() {
        drawPath.reset()
        val fraction = if (_max > 0f) (_progress / _max).coerceIn(0f, 1f) else 0f
        if (fraction > 0f) {
            pathMeasure.getSegment(0f, pathMeasure.length * fraction, drawPath, true)
        }
        pathDirty = false
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(pathTrack, trackPaint)

        if (pathDirty) {
            rebuildProgressPath()
        }

        if (_progress > 0f) {
            canvas.drawPath(drawPath, progressPaint)
        }
    }

    companion object {
        private const val DEFAULT_STROKE_WIDTH_DP = 10f
        private const val TRACK_TOUCH_TOLERANCE_DP = 8f
        private const val TRACK_COLOR = 0x33FFFFFF
        private const val DEFAULT_PROGRESS_COLOR = 0xFF4CAF50.toInt()
    }
}
