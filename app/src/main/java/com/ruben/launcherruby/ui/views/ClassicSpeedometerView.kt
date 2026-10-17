package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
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
import android.view.animation.DecelerateInterpolator
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.home.dashboard.ClassicCompassTapeResolver
import com.ruben.launcherruby.ui.home.dashboard.ClassicNeedleMotionPolicy
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Classic speedometer dial with a subtle, non-intrusive heading/compass ribbon along the outer top arc.
 * The speedometer scale and digital speed reading are the prominent elements of the instrument,
 * with the digital speed positioned lower down to prevent any overlap with the scale markers.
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
    private val speedTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

    // ── Subtle Compass Tape Paints ───────────────────────────────────────
    private val compassTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val compassTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(FONT_CONDENSED, Typeface.NORMAL)
    }
    private val compassNorthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(FONT_CONDENSED, Typeface.BOLD)
    }
    private val zenithPointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val zenithPointerPath = Path()

    private val arcBounds = RectF()
    private val needlePath = Path()
    private val speedTickPoints = FloatArray(TICK_COUNT * POINTS_PER_TICK)
    private val speedLabelPoints = FloatArray(SCALE_LABELS_COUNT * POINTS_PER_LABEL)
    private val scaleLabels = arrayOf("0", "90", "180")

    private var speedInKm = true
    private var speedKmh: Int? = null
    private var unitText = HomeTelemetryFormatter.speedUnit(true)
    private var state = ClassicSpeedometerState.from(null)
    private var renderedNeedleFraction = state.needleFraction
    private var speedAnimator: ValueAnimator? = null
    private var lastSpeedFrameTime = 0L
    private var lastBearingFrameTime = 0L
    private var displayText = state.displayText
    private var centerX = 0f
    private var centerY = 0f
    private var radius = 0f
    private var hubRadius = 0f
    private var valueBaseline = 0f
    private var unitBaseline = 0f
    private var compassTextBaselineOffset = 0f
    private var compassNorthBaselineOffset = 0f

    // ── Bearing & Heading State ──────────────────────────────────────────
    private var renderedBearing = 0f
    private var targetBearing = 0f
    private var bearingAnimator: ValueAnimator? = null

    init {
        if (isInEditMode) {
            state = ClassicSpeedometerState.from(PREVIEW_SPEED_KMH)
            renderedNeedleFraction = state.needleFraction
            displayText = state.displayText
            renderedBearing = 0f
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateAccessibilityDescription(state)
    }

    private var motionActive = true
    private var motionVisible = false
    private var frameIntervalMs: Long? = ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS

    fun setThermalLevel(level: ThermalLevel) {
        val interval = ThermalRenderBudget.intervalMs(level)
        if (frameIntervalMs == interval) return
        frameIntervalMs = interval
        syncMotionVisibility()
        if (canRender()) invalidate()
    }

    fun setMotionActive(active: Boolean) {
        motionActive = active
        if (isAttachedToWindow) syncMotionVisibility()
    }

    private fun canRender(): Boolean =
        motionActive && isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun canAnimate(): Boolean = canRender() && frameIntervalMs != null

    private fun stopMotion() {
        speedAnimator?.cancel()
        speedAnimator = null
        bearingAnimator?.cancel()
        bearingAnimator = null
        renderedNeedleFraction = state.needleFraction
        renderedBearing = targetBearing
    }

    private fun syncMotionVisibility() {
        val visible = canAnimate()
        if (visible == motionVisible) return
        motionVisible = visible
        stopMotion()
        if (visible) invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncMotionVisibility()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) syncMotionVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncMotionVisibility()
    }

    fun setSpeed(speedKmh: Int?) {
        this.speedKmh = speedKmh
        val next = ClassicSpeedometerState.from(speedKmh, speedInKm)
        if (next == state) return

        state = next
        displayText = next.displayText
        updateAccessibilityDescription(next)
        if (!isAttachedToWindow) {
            speedAnimator?.cancel()
            speedAnimator = null
            renderedNeedleFraction = next.needleFraction
        } else if (!canAnimate()) {
            stopMotion()
        } else {
            animateNeedleTo(
                targetFraction = next.needleFraction,
                hasData = next.displayText != "--",
            )
        }
        if (canRender()) invalidate()
    }

    fun setSpeedUnit(inKm: Boolean) {
        if (speedInKm == inKm) return
        speedInKm = inKm
        unitText = HomeTelemetryFormatter.speedUnit(inKm)
        scaleLabels[1] = HomeTelemetryFormatter.formatSpeed(90, inKm)
        scaleLabels[2] = HomeTelemetryFormatter.formatSpeed(180, inKm)
        setSpeed(speedKmh)
        updateAccessibilityDescription(state)
        invalidate()
    }

    private fun animateNeedleTo(targetFraction: Float, hasData: Boolean) {
        speedAnimator?.cancel()
        speedAnimator = null

        if (!hasData) {
            renderedNeedleFraction = 0f
            invalidate()
            return
        }

        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = renderedNeedleFraction,
            targetFraction = targetFraction,
        )
        if (!decision.animate) {
            renderedNeedleFraction = decision.toFraction
            invalidate()
            return
        }

        speedAnimator = ValueAnimator.ofFloat(
            decision.fromFraction,
            decision.toFraction,
        ).apply {
            duration = decision.durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                if (!canAnimate()) return@addUpdateListener
                renderedNeedleFraction = animator.animatedValue as Float
                val now = android.os.SystemClock.uptimeMillis()
                if (animator.animatedFraction < 1f && now - lastSpeedFrameTime < (frameIntervalMs ?: return@addUpdateListener)) return@addUpdateListener
                lastSpeedFrameTime = now
                invalidate()
            }
            start()
        }
    }

    fun setBearing(bearingDeg: Float?) {
        if (bearingDeg == null || !bearingDeg.isFinite()) return
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            post { setBearing(bearingDeg) }
            return
        }
        val normalizedTarget = ((bearingDeg % 360f) + 360f) % 360f
        if (abs(normalizedTarget - targetBearing) < 0.3f) return
        targetBearing = normalizedTarget
        if (!canAnimate()) {
            stopMotion()
            if (canRender()) invalidate()
            return
        }

        bearingAnimator?.cancel()
        val start = renderedBearing
        var delta = (normalizedTarget - start) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f

        bearingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (!canAnimate()) return@addUpdateListener
                val fraction = anim.animatedFraction
                renderedBearing = ((start + delta * fraction) % 360f + 360f) % 360f
                val now = android.os.SystemClock.uptimeMillis()
                if (fraction < 1f && now - lastBearingFrameTime < (frameIntervalMs ?: return@addUpdateListener)) return@addUpdateListener
                lastBearingFrameTime = now
                invalidate()
            }
            start()
        }
    }

    private fun updateAccessibilityDescription(state: ClassicSpeedometerState) {
        contentDescription = if (state.displayText == "--") {
            resources.getString(R.string.classic_speedometer_no_data)
        } else {
            resources.getString(if (speedInKm) R.string.classic_speedometer_value else R.string.classic_speedometer_value_mph, state.displayText)
        }
    }

    fun setAccentColor(color: Int) {
        if (color == accentColor) return

        accentColor = color
        needlePaint.color = color
        compassNorthPaint.color = color
        zenithPointerPaint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return

        // 1. Subtle Outer Compass Heading Ribbon
        drawCompassTape(canvas)
        drawZenithPointer(canvas)

        // 2. Main Speedometer Dial Arc
        canvas.drawArc(arcBounds, ARC_START_DEGREES, ARC_SWEEP_DEGREES, false, arcPaint)

        // 3. Main Speedometer Ticks (batched)
        canvas.drawLines(speedTickPoints, speedTickPaint)

        // 4. Main Speedometer Numbers ("0", "90", "180")
        var labelIndex = 0
        var labelPointIndex = 0
        while (labelIndex < SCALE_LABELS_COUNT) {
            canvas.drawText(
                scaleLabels[labelIndex],
                speedLabelPoints[labelPointIndex],
                speedLabelPoints[labelPointIndex + 1],
                scaleTextPaint
            )
            labelIndex++
            labelPointIndex += POINTS_PER_LABEL
        }

        // 5. Speed Needle
        canvas.save()
        canvas.rotate(
            ARC_START_DEGREES + ARC_SWEEP_DEGREES * renderedNeedleFraction,
            centerX,
            centerY,
        )
        drawNeedle(canvas)
        canvas.restore()

        // 6. Hub, Digital Speed ("0") and Unit ("km/h") comfortably below scale labels
        canvas.drawCircle(centerX, centerY, hubRadius, hubPaint)
        canvas.drawText(displayText, centerX, valueBaseline, valueTextPaint)
        canvas.drawText(unitText, centerX, unitBaseline, unitTextPaint)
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

        // Speedometer arc sits cleanly at SPEED_ARC_FRACTION of radius
        val speedArcRadius = radius * SPEED_ARC_FRACTION
        arcBounds.set(centerX - speedArcRadius, centerY - speedArcRadius, centerX + speedArcRadius, centerY + speedArcRadius)

        val density = resources.displayMetrics.density
        arcPaint.strokeWidth = maxOf(radius * ARC_STROKE_FRACTION, density * 1.5f)
        speedTickPaint.strokeWidth = maxOf(radius * TICK_STROKE_FRACTION, density * 1.2f)
        compassTickPaint.strokeWidth = maxOf(radius * 0.008f, density * 0.8f)

        compassTextPaint.textSize = radius * 0.052f
        compassNorthPaint.textSize = radius * 0.065f
        scaleTextPaint.textSize = radius * SCALE_TEXT_SIZE_FRACTION
        valueTextPaint.textSize = radius * VALUE_TEXT_SIZE_FRACTION
        unitTextPaint.textSize = radius * UNIT_TEXT_SIZE_FRACTION
        hubRadius = radius * HUB_RADIUS_FRACTION

        // Digital speed ("0") placed lower down, well separated from the top "90"
        valueBaseline = centeredBaseline(centerY + radius * VALUE_CENTER_FRACTION, valueTextPaint)
        unitBaseline = centeredBaseline(centerY + radius * UNIT_CENTER_FRACTION, unitTextPaint)
        compassTextBaselineOffset = (compassTextPaint.ascent() + compassTextPaint.descent()) / 2f
        compassNorthBaselineOffset = (compassNorthPaint.ascent() + compassNorthPaint.descent()) / 2f

        rebuildSpeedTicks()
        rebuildSpeedLabels()
        rebuildNeedle()
        rebuildZenithPointer(density)
    }

    private fun drawNeedle(canvas: Canvas) {
        canvas.drawPath(needlePath, needlePaint)
    }

    private fun drawZenithPointer(canvas: Canvas) {
        canvas.drawPath(zenithPointerPath, zenithPointerPaint)
    }

    private inline fun withCompassProjection(
        delta: Float,
        action: (cosA: Float, sinA: Float, alphaFraction: Float) -> Unit
    ) {
        if (abs(delta) > ClassicCompassTapeResolver.FOV_HALF_DEGREES) return
        val screenAngle = ClassicCompassTapeResolver.TOP_ZENITH_DEGREES + delta
        val normalizedAbs = abs(delta) / ClassicCompassTapeResolver.FOV_HALF_DEGREES
        val alphaFraction = (1f - normalizedAbs * normalizedAbs).coerceIn(0f, 1f)
        val angleRad = Math.toRadians(screenAngle.toDouble())
        action(cos(angleRad).toFloat(), sin(angleRad).toFloat(), alphaFraction)
    }

    private fun drawCompassTape(canvas: Canvas) {
        val outerRadius = radius * 0.98f
        val tickMajorInner = outerRadius - radius * 0.024f
        val tickMinorInner = outerRadius - radius * 0.014f
        val labelRadius = radius * 0.90f

        // Draw Subtle Compass Ticks
        var deg = 0f
        while (deg < 360f) {
            val delta = ClassicCompassTapeResolver.deltaDegrees(deg, renderedBearing)
            withCompassProjection(delta) { cosA, sinA, alphaFraction ->
                val innerR = if (deg % 30f == 0f) tickMajorInner else tickMinorInner
                compassTickPaint.alpha = (alphaFraction * 130).toInt().coerceIn(0, 255)
                canvas.drawLine(
                    centerX + cosA * outerRadius,
                    centerY + sinA * outerRadius,
                    centerX + cosA * innerR,
                    centerY + sinA * innerR,
                    compassTickPaint
                )
            }
            deg += 10f
        }

        // Draw Subtle Compass Labels (N, 30, 60, E, 120, 150, S, 210, 240, O, 300, 330)
        val markers = ClassicCompassTapeResolver.MARKERS
        var markerIndex = 0
        while (markerIndex < markers.size) {
            val marker = markers[markerIndex]
            val delta = ClassicCompassTapeResolver.deltaDegrees(marker.headingDegrees, renderedBearing)
            withCompassProjection(delta) { cosA, sinA, alphaFraction ->
                val textX = centerX + cosA * labelRadius
                val textY = centerY + sinA * labelRadius
                val targetPaint = if (marker.isNorth) compassNorthPaint else compassTextPaint
                val maxAlpha = if (marker.isNorth) 220 else 140
                targetPaint.alpha = (alphaFraction * maxAlpha).toInt().coerceIn(0, 255)
                val baseline = textY - if (marker.isNorth) compassNorthBaselineOffset else compassTextBaselineOffset
                canvas.drawText(marker.label, textX, baseline, targetPaint)
            }
            markerIndex++
        }
    }

    private fun rebuildZenithPointer(density: Float) {
        val pointerSize = 4.5f * density
        val topY = centerY - radius * 0.99f
        zenithPointerPath.reset()
        zenithPointerPath.moveTo(centerX, topY + pointerSize)
        zenithPointerPath.lineTo(centerX - pointerSize * 0.6f, topY)
        zenithPointerPath.lineTo(centerX + pointerSize * 0.6f, topY)
        zenithPointerPath.close()
    }

    private fun rebuildSpeedTicks() {
        var tick = 0
        var pointIndex = 0
        val tickOuterRadius = radius * SPEED_ARC_FRACTION
        while (tick < TICK_COUNT) {
            val angle = Math.toRadians((ARC_START_DEGREES + tick * TICK_DEGREES).toDouble())
            val isMajorTick = tick == 0 || tick == TICK_COUNT / 2 || tick == TICK_COUNT - 1
            val innerRadius = tickOuterRadius - radius * if (isMajorTick) MAJOR_TICK_FRACTION else MINOR_TICK_FRACTION
            val cosine = cos(angle).toFloat()
            val sine = sin(angle).toFloat()

            speedTickPoints[pointIndex] = centerX + cosine * tickOuterRadius
            speedTickPoints[pointIndex + 1] = centerY + sine * tickOuterRadius
            speedTickPoints[pointIndex + 2] = centerX + cosine * innerRadius
            speedTickPoints[pointIndex + 3] = centerY + sine * innerRadius
            tick++
            pointIndex += POINTS_PER_TICK
        }
    }

    private fun rebuildSpeedLabels() {
        var labelIndex = 0
        var pointIndex = 0
        val labelRadius = radius * SPEED_LABEL_RADIUS_FRACTION
        while (labelIndex < SCALE_LABELS_COUNT) {
            val angle = Math.toRadians((ARC_START_DEGREES + labelIndex * LABEL_DEGREES).toDouble())
            val textCenterY = centerY + sin(angle).toFloat() * labelRadius

            speedLabelPoints[pointIndex] = centerX + cos(angle).toFloat() * labelRadius
            speedLabelPoints[pointIndex + 1] = centeredBaseline(textCenterY, scaleTextPaint)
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

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        speedAnimator?.cancel()
        speedAnimator = null
        renderedNeedleFraction = state.needleFraction
        bearingAnimator?.cancel()
        bearingAnimator = null
        renderedBearing = targetBearing
        motionVisible = false
    }

    private companion object {
        private const val PREVIEW_SPEED_KMH = 56
        private const val FONT_CONDENSED = "sans-serif-condensed"

        private const val ARC_START_DEGREES = 180f
        private const val ARC_SWEEP_DEGREES = 180f
        private const val TICK_COUNT = 19
        private const val TICK_DEGREES = ARC_SWEEP_DEGREES / (TICK_COUNT - 1)
        private const val SCALE_LABELS_COUNT = 3
        private const val LABEL_DEGREES = ARC_SWEEP_DEGREES / (SCALE_LABELS_COUNT - 1)
        private const val POINTS_PER_TICK = 4
        private const val POINTS_PER_LABEL = 2

        private const val DIAL_RADIUS_FRACTION = 0.94f
        private const val DIAL_BOTTOM_INSET_FRACTION = 0.08f
        private const val SPEED_ARC_FRACTION = 0.82f
        private const val SPEED_LABEL_RADIUS_FRACTION = 0.68f

        private const val ARC_STROKE_FRACTION = 0.020f
        private const val TICK_STROKE_FRACTION = 0.014f
        private const val MAJOR_TICK_FRACTION = 0.09f
        private const val MINOR_TICK_FRACTION = 0.045f

        // Digital readout positioned safely lower down:
        private const val VALUE_CENTER_FRACTION = -0.22f
        private const val UNIT_CENTER_FRACTION = -0.06f
        private const val SCALE_TEXT_SIZE_FRACTION = 0.095f
        private const val VALUE_TEXT_SIZE_FRACTION = 0.28f
        private const val UNIT_TEXT_SIZE_FRACTION = 0.085f

        private const val NEEDLE_LENGTH_FRACTION = 0.64f
        private const val NEEDLE_TAIL_FRACTION = 0.09f
        private const val NEEDLE_BASE_HALF_WIDTH_FRACTION = 0.026f
        private const val HUB_RADIUS_FRACTION = 0.040f

        private const val TRACK_COLOR = 0x55FFFFFF
        private const val TICK_COLOR = 0xEEFFFFFF.toInt()
        private const val SCALE_TEXT_COLOR = 0xFFFFFFFF.toInt()
        private const val UNIT_TEXT_COLOR = 0xAAFFFFFF.toInt()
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
