package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Vertical volume track + thumb matching [com.ruben.launcherruby.R.id.classicVolumeSeek] without rotating a SeekBar. */
class VerticalVolumeSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var max: Int = 15
        set(value) {
            val clamped = value.coerceAtLeast(1)
            if (field == clamped) return
            field = clamped
            if (progress > clamped) progress = clamped else invalidate()
        }

    var progress: Int = 8
        set(value) {
            val clamped = value.coerceIn(0, max)
            if (field == clamped) return
            field = clamped
            invalidate()
        }

    var onVolumeInteraction: ((progress: Int?, finished: Boolean) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF45434E.toInt() }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF36D36A.toInt() }
    private val trackRect = RectF()
    private val progressRect = RectF()

    fun setColors(accent: Int, track: Int) {
        if (progressPaint.color == accent && trackPaint.color == track) return
        progressPaint.color = accent
        trackPaint.color = track
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val thumbRadius = 8f * density
        val trackHalfWidth = 4f * density
        val top = paddingTop + thumbRadius
        val bottom = (height - paddingBottom - thumbRadius).coerceAtLeast(top + 1f)
        val centerX = width / 2f
        trackRect.set(centerX - trackHalfWidth, top, centerX + trackHalfWidth, bottom)
        canvas.drawRoundRect(trackRect, trackHalfWidth, trackHalfWidth, trackPaint)

        val fraction = progress.toFloat() / max.toFloat()
        val thumbY = bottom - (bottom - top) * fraction
        progressRect.set(centerX - trackHalfWidth, thumbY, centerX + trackHalfWidth, bottom)
        canvas.drawRoundRect(progressRect, trackHalfWidth, trackHalfWidth, progressPaint)
        canvas.drawCircle(centerX, thumbY, thumbRadius, progressPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onVolumeInteraction?.invoke(null, true)
                return true
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val finished = event.actionMasked == MotionEvent.ACTION_UP
                parent?.requestDisallowInterceptTouchEvent(!finished)
                val thumbRadius = 8f * resources.displayMetrics.density
                val top = paddingTop + thumbRadius
                val bottom = (height - paddingBottom - thumbRadius).coerceAtLeast(top + 1f)
                val fraction = ((bottom - event.y) / (bottom - top)).coerceIn(0f, 1f)
                val value = (fraction * max + 0.5f).toInt().coerceIn(0, max)
                val changed = value != progress
                if (changed) progress = value
                if (finished) performClick()
                if (event.actionMasked == MotionEvent.ACTION_DOWN || changed || finished) {
                    onVolumeInteraction?.invoke(value, finished)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
