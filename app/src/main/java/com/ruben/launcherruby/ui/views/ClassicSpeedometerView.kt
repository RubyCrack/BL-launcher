package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerState
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Static classic instrument dial. Geometry is rebuilt only after a size change so telemetry
 * updates only replace the immutable presentation state and schedule a redraw when needed.
 */
class ClassicSpeedometerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var accentColor = resolveThemeAccent(context)

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TRACK_COLOR
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TICK_COLOR
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val hubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val scaleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SCALE_TEXT_COLOR
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(FONT_CONDENSED, Typeface.BOLD)
    }
    private val valueTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(FONT_CONDENSED, Typeface.BOLD)
    }
    private val unitTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UNIT_TEXT_COLOR
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(FONT_CONDENSED, Typeface.NORMAL)
    }

    private val arcBounds = RectF()
    private val needlePath = Path()
    private val tickPoints = FloatArray(TICK_COUNT * POINTS_PER_TICK)
    private val labelPoints = FloatArray(SCALE_LABELS_COUNT * POINTS_PER_LABEL)
    private val scaleLabels = arrayOf("0", "90", "180")

    private var state = ClassicSpeedometerState.from(null)
    private var displayText = state.displayText
    private var centerX = 0f
    private var centerY = 0f
    private var radius = 0f
    private var hubRadius = 0f
    private var valueBaseline = 0f
    private var unitBaseline = 0f

    init {
        if (isInEditMode) {
            state = ClassicSpeedometerState.from(PREVIEW_SPEED_KMH)
            displayText = state.displayText
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateAccessibilityDescription(state)
    }

    fun setSpeed(speedKmh: Int?) {
        val next = ClassicSpeedometerState.from(speedKmh)
        if (next == state) return

        state = next
        displayText = next.displayText
        updateAccessibilityDescription(next)
        invalidate()
    }

    private fun updateAccessibilityDescription(state: ClassicSpeedometerState) {
        contentDescription = if (state.displayText == "--") {
            resources.getString(R.string.classic_speedometer_no_data)
        } else {
            resources.getString(R.string.classic_speedometer_value, state.displayText)
        }
    }

    fun setAccentColor(color: Int) {
        if (color == accentColor) return

        accentColor = color
        needlePaint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return

        canvas.drawArc(arcBounds, ARC_START_DEGREES, ARC_SWEEP_DEGREES, false, arcPaint)

        var tickIndex = 0
        var pointIndex = 0
        while (tickIndex < TICK_COUNT) {
            canvas.drawLine(
                tickPoints[pointIndex],
                tickPoints[pointIndex + 1],
                tickPoints[pointIndex + 2],
                tickPoints[pointIndex + 3],
                tickPaint
            )
            tickIndex++
            pointIndex += POINTS_PER_TICK
        }

        var labelIndex = 0
        var labelPointIndex = 0
        while (labelIndex < SCALE_LABELS_COUNT) {
            canvas.drawText(
                scaleLabels[labelIndex],
                labelPoints[labelPointIndex],
                labelPoints[labelPointIndex + 1],
                scaleTextPaint
            )
            labelIndex++
            labelPointIndex += POINTS_PER_LABEL
        }

        canvas.save()
        canvas.rotate(ARC_START_DEGREES + ARC_SWEEP_DEGREES * state.needleFraction, centerX, centerY)
        drawNeedle(canvas)
        canvas.restore()

        canvas.drawCircle(centerX, centerY, hubRadius, hubPaint)
        canvas.drawText(displayText, centerX, valueBaseline, valueTextPaint)
        canvas.drawText(UNIT_LABEL, centerX, unitBaseline, unitTextPaint)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)

        val contentWidth = (w - paddingLeft - paddingRight).toFloat()
        val contentHeight = (h - paddingTop - paddingBottom).toFloat()
        radius = min(
            contentWidth / 2f,
            contentHeight / (1f + DIAL_BOTTOM_INSET_FRACTION)
        ) * DIAL_RADIUS_FRACTION
        if (radius <= 0f) return

        centerX = paddingLeft + contentWidth / 2f
        centerY = paddingTop + contentHeight - radius * DIAL_BOTTOM_INSET_FRACTION
        arcBounds.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius)

        val density = resources.displayMetrics.density
        arcPaint.strokeWidth = maxOf(radius * ARC_STROKE_FRACTION, density)
        tickPaint.strokeWidth = maxOf(radius * TICK_STROKE_FRACTION, density)
        scaleTextPaint.textSize = radius * SCALE_TEXT_SIZE_FRACTION
        valueTextPaint.textSize = radius * VALUE_TEXT_SIZE_FRACTION
        unitTextPaint.textSize = radius * UNIT_TEXT_SIZE_FRACTION
        hubRadius = radius * HUB_RADIUS_FRACTION

        valueBaseline = centeredBaseline(centerY + radius * VALUE_CENTER_FRACTION, valueTextPaint)
        unitBaseline = centeredBaseline(centerY + radius * UNIT_CENTER_FRACTION, unitTextPaint)

        rebuildTicks()
        rebuildLabels()
        rebuildNeedle()
    }

    private fun drawNeedle(canvas: Canvas) {
        canvas.drawPath(needlePath, needlePaint)
    }

    private fun rebuildTicks() {
        var tick = 0
        var pointIndex = 0
        while (tick < TICK_COUNT) {
            val angle = Math.toRadians((ARC_START_DEGREES + tick * TICK_DEGREES).toDouble())
            val outerRadius = radius - arcPaint.strokeWidth / 2f
            val isMajorTick = tick == 0 || tick == TICK_COUNT / 2 || tick == TICK_COUNT - 1
            val innerRadius = outerRadius - radius * if (isMajorTick) MAJOR_TICK_FRACTION else MINOR_TICK_FRACTION
            val cosine = cos(angle).toFloat()
            val sine = sin(angle).toFloat()

            tickPoints[pointIndex] = centerX + cosine * outerRadius
            tickPoints[pointIndex + 1] = centerY + sine * outerRadius
            tickPoints[pointIndex + 2] = centerX + cosine * innerRadius
            tickPoints[pointIndex + 3] = centerY + sine * innerRadius
            tick++
            pointIndex += POINTS_PER_TICK
        }
    }

    private fun rebuildLabels() {
        var labelIndex = 0
        var pointIndex = 0
        while (labelIndex < SCALE_LABELS_COUNT) {
            val angle = Math.toRadians((ARC_START_DEGREES + labelIndex * LABEL_DEGREES).toDouble())
            val labelRadius = radius * LABEL_RADIUS_FRACTION
            val textCenterY = centerY + sin(angle).toFloat() * labelRadius

            labelPoints[pointIndex] = centerX + cos(angle).toFloat() * labelRadius
            labelPoints[pointIndex + 1] = centeredBaseline(textCenterY, scaleTextPaint)
            labelIndex++
            pointIndex += POINTS_PER_LABEL
        }
    }

    private fun rebuildNeedle() {
        val halfBaseWidth = radius * NEEDLE_BASE_HALF_WIDTH_FRACTION
        val tipX = centerX + radius * NEEDLE_LENGTH_FRACTION
        needlePath.reset()
        needlePath.moveTo(centerX - radius * NEEDLE_TAIL_FRACTION, centerY)
        needlePath.lineTo(centerX, centerY - halfBaseWidth)
        needlePath.lineTo(tipX, centerY)
        needlePath.lineTo(centerX, centerY + halfBaseWidth)
        needlePath.close()
    }

    private fun centeredBaseline(centerY: Float, paint: Paint): Float =
        centerY - (paint.ascent() + paint.descent()) / 2f

    private companion object {
        private const val PREVIEW_SPEED_KMH = 56
        private const val UNIT_LABEL = "km/h"
        private const val FONT_CONDENSED = "sans-serif-condensed"

        private const val ARC_START_DEGREES = 180f
        private const val ARC_SWEEP_DEGREES = 180f
        private const val TICK_COUNT = 19
        private const val TICK_DEGREES = ARC_SWEEP_DEGREES / (TICK_COUNT - 1)
        private const val SCALE_LABELS_COUNT = 3
        private const val LABEL_DEGREES = ARC_SWEEP_DEGREES / (SCALE_LABELS_COUNT - 1)
        private const val POINTS_PER_TICK = 4
        private const val POINTS_PER_LABEL = 2

        private const val DIAL_RADIUS_FRACTION = 0.92f
        private const val DIAL_BOTTOM_INSET_FRACTION = 0.08f
        private const val ARC_STROKE_FRACTION = 0.018f
        private const val TICK_STROKE_FRACTION = 0.012f
        private const val MAJOR_TICK_FRACTION = 0.13f
        private const val MINOR_TICK_FRACTION = 0.065f
        private const val LABEL_RADIUS_FRACTION = 0.78f
        private const val VALUE_CENTER_FRACTION = -0.48f
        private const val UNIT_CENTER_FRACTION = -0.29f
        private const val SCALE_TEXT_SIZE_FRACTION = 0.10f
        private const val VALUE_TEXT_SIZE_FRACTION = 0.30f
        private const val UNIT_TEXT_SIZE_FRACTION = 0.09f
        private const val NEEDLE_LENGTH_FRACTION = 0.72f
        private const val NEEDLE_TAIL_FRACTION = 0.10f
        private const val NEEDLE_BASE_HALF_WIDTH_FRACTION = 0.028f
        private const val HUB_RADIUS_FRACTION = 0.045f

        private const val TRACK_COLOR = 0x55FFFFFF
        private const val TICK_COLOR = 0xCCFFFFFF.toInt()
        private const val SCALE_TEXT_COLOR = 0xCCFFFFFF.toInt()
        private const val UNIT_TEXT_COLOR = 0x99FFFFFF.toInt()
        private const val DEFAULT_ACCENT_COLOR = 0xFF00BCD4.toInt()

        private fun resolveThemeAccent(context: Context): Int {
            val value = TypedValue()
            return if (context.theme.resolveAttribute(android.R.attr.colorAccent, value, true)) {
                value.data
            } else {
                DEFAULT_ACCENT_COLOR
            }
        }
    }
}
