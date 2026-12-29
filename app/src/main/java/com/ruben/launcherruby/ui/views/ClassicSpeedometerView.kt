package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.ui.common.UiTypography
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import com.ruben.launcherruby.ui.home.dashboard.ClassicCompassTapeResolver
import com.ruben.launcherruby.ui.home.dashboard.ClassicNeedleMotionPolicy
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerState
import com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerTextSizes
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ceil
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
        typeface = UiTypography.condensedBold
    }
    private val valueTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = UiTypography.condensedBold
    }
    private val unitTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UNIT_TEXT_COLOR
        textAlign = Paint.Align.CENTER
        typeface = UiTypography.condensedNormal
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
        typeface = UiTypography.condensedNormal
    }
    private val compassNorthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = UiTypography.condensedBold
    }
    private val zenithPointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val zenithPointerPath = Path()

    private val arcBounds = RectF()
    private val readoutBounds = RectF()
    private val needlePath = Path()
    private val speedTickPoints = FloatArray(TICK_COUNT * POINTS_PER_TICK)
    private val speedLabelPoints = FloatArray(SCALE_LABELS_COUNT * POINTS_PER_LABEL)
    private val scaleLabels = arrayOf("0", "90", "180")

    private var speedInKm = true
    private var speedKmh: Int? = null
    private var unitText = HomeTelemetryFormatter.speedUnit(true)
    private var state = ClassicSpeedometerState.from(null)
    private var renderedNeedleFraction = state.needleFraction
    private var speedAnimActive = false
    private var speedAnimStartMs = 0L
    private var speedAnimDurationMs = 0L
    private var speedFromFraction = 0f
    private var speedToFraction = 0f
    private var displayText = state.displayText
    private var centerX = 0f
    private var centerY = 0f
    private var radius = 0f
    private var hubRadius = 0f
    private var valueBaseline = 0f
    private var unitBaseline = 0f
    private var compassTextBaselineOffset = 0f
    private var compassNorthBaselineOffset = 0f
    private var compassLabelHalfFov = 60f
    private var showScaleLabels = true

    // ── Bearing & Heading State ──────────────────────────────────────────
    private var renderedBearing: Float? = null
    private var targetBearing: Float? = null
    private var bearingAnimActive = false
    private var bearingAnimStartMs = 0L
    private var bearingFromDeg = 0f
    private var bearingToDeg = 0f

    init {
        if (isInEditMode) {
            state = ClassicSpeedometerState.from(PREVIEW_SPEED_KMH)
            renderedNeedleFraction = state.needleFraction
            displayText = state.displayText
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateAccessibilityDescription(state)
    }

    private var motionActive = true
    private var motionVisible = false
    private var frameIntervalMs: Long? = ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
    // Integer milliseconds must round up to keep the instrument at strictly <=30 FPS.
    private val frameScheduler = ViewFrameScheduler(this, ThermalRenderBudget.STRICT_30FPS_FRAME_INTERVAL_MS, ::canRender)

    fun setThermalLevel(level: ThermalLevel) {
        val interval = ThermalRenderBudget.intervalMs(level)
        if (frameIntervalMs == interval) return
        frameIntervalMs = interval
        if (interval == null) stopMotion()
        frameScheduler.updateInterval(interval?.coerceAtLeast(ThermalRenderBudget.STRICT_30FPS_FRAME_INTERVAL_MS))
        if (interval == null) frameScheduler.request()
    }

    fun setMotionActive(active: Boolean) {
        motionActive = active
        if (isAttachedToWindow) syncMotionVisibility()
    }

    private fun canRender(): Boolean =
        motionActive && isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun canAnimate(): Boolean = canRender() && frameIntervalMs != null && ValueAnimator.areAnimatorsEnabled()

    private fun stopMotion() {
        speedAnimActive = false
        bearingAnimActive = false
        renderedNeedleFraction = state.needleFraction
        renderedBearing = targetBearing
    }

    private fun syncMotionVisibility() {
        val visible = canRender()
        if (!visible) frameScheduler.cancel()
        if (visible == motionVisible) return
        motionVisible = visible
        stopMotion()
        if (visible) frameScheduler.request()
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
        if (this.speedKmh == speedKmh) return
        this.speedKmh = speedKmh
        val next = ClassicSpeedometerState.from(speedKmh, speedInKm)
        if (next == state) return
        updateReadout(next)
        if (!isAttachedToWindow) {
            speedAnimActive = false
            renderedNeedleFraction = next.needleFraction
        } else if (!canAnimate()) {
            stopMotion()
        } else {
            animateNeedleTo(
                targetFraction = next.needleFraction,
                hasData = next.hasData,
            )
        }
        frameScheduler.request()
    }

    fun setSpeedUnit(inKm: Boolean) {
        if (speedInKm == inKm) return
        speedInKm = inKm
        unitText = HomeTelemetryFormatter.speedUnit(inKm)
        scaleLabels[1] = HomeTelemetryFormatter.formatSpeed(90, inKm)
        scaleLabels[2] = HomeTelemetryFormatter.formatSpeed(180, inKm)
        // The needle always uses km/h. A unit change only affects text.
        updateReadout(ClassicSpeedometerState.from(speedKmh, speedInKm))
        frameScheduler.request()
    }

    private fun updateReadout(next: ClassicSpeedometerState) {
        state = next
        displayText = next.displayText
        updateReadoutBounds()
        updateAccessibilityDescription(next)
    }

    private fun animateNeedleTo(targetFraction: Float, hasData: Boolean) {
        speedAnimActive = false

        if (!hasData) {
            renderedNeedleFraction = 0f
            return
        }

        val decision = ClassicNeedleMotionPolicy.resolve(
            currentFraction = renderedNeedleFraction,
            targetFraction = targetFraction,
        )
        val arcPx = radius * NEEDLE_LENGTH_FRACTION * Math.PI.toFloat()
        if (!decision.animate || (arcPx > 0f && abs(decision.toFraction - decision.fromFraction) * arcPx < 2f)) {
            renderedNeedleFraction = decision.toFraction
            return
        }

        speedFromFraction = decision.fromFraction
        speedToFraction = decision.toFraction
        speedAnimDurationMs = decision.durationMs.coerceAtLeast(1L)
        speedAnimStartMs = android.os.SystemClock.elapsedRealtime()
        speedAnimActive = true
    }

    fun setBearing(bearingDeg: Float?) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            post { setBearing(bearingDeg) }
            return
        }
        val normalizedTarget = ClassicCompassTapeResolver.normalize(bearingDeg)
        val previousTarget = targetBearing
        if (normalizedTarget == null && previousTarget == null && renderedBearing == null) return
        if (normalizedTarget != null && previousTarget != null &&
            abs(ClassicCompassTapeResolver.deltaDegrees(normalizedTarget, previousTarget)) < 0.3f) return
        bearingAnimActive = false
        val start = renderedBearing
        targetBearing = normalizedTarget
        if (normalizedTarget == null || start == null || !canAnimate()) {
            renderedBearing = normalizedTarget
            frameScheduler.request()
            return
        }

        val pxPerDegree = radius * COMPASS_RADIUS_FRACTION * (Math.PI / 180).toFloat()
        val delta = ClassicCompassTapeResolver.deltaDegrees(normalizedTarget, start)
        if (pxPerDegree > 0f && abs(delta) * pxPerDegree < 2f) {
            renderedBearing = normalizedTarget
            frameScheduler.request()
            return
        }
        bearingFromDeg = start
        bearingToDeg = normalizedTarget
        bearingAnimStartMs = android.os.SystemClock.elapsedRealtime()
        bearingAnimActive = true
        frameScheduler.request()
    }

    private fun updateAccessibilityDescription(state: ClassicSpeedometerState) {
        contentDescription = if (!state.hasData) {
            resources.getString(R.string.classic_speedometer_no_data)
        } else {
            resources.getString(if (speedInKm) R.string.classic_speedometer_value else R.string.classic_speedometer_value_mph, state.displayText)
        }
    }

    fun setThemeColors(color: Int, compassTextColor: Int) {
        if (color == accentColor && compassTextPaint.color == compassTextColor) return

        accentColor = color
        needlePaint.color = color
        compassNorthPaint.color = compassTextColor
        compassTextPaint.color = compassTextColor
        zenithPointerPaint.color = color
        frameScheduler.request()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 0f) return
        stepAnimations()

        // 1. Subtle Outer Compass Heading Ribbon
        renderedBearing?.let { bearing ->
            drawCompassTape(canvas, bearing)
            drawZenithPointer(canvas)
        }

        // 2. Main Speedometer Dial Arc
        canvas.drawArc(arcBounds, ARC_START_DEGREES, ARC_SWEEP_DEGREES, false, arcPaint)

        // 3. Main Speedometer Ticks (batched)
        canvas.drawLines(speedTickPoints, speedTickPaint)

        // 4. Main Speedometer Numbers ("0", "90", "180")
        var labelIndex = 0
        var labelPointIndex = 0
        while (showScaleLabels && labelIndex < SCALE_LABELS_COUNT) {
            canvas.drawText(
                scaleLabels[labelIndex],
                speedLabelPoints[labelPointIndex],
                speedLabelPoints[labelPointIndex + 1],
                scaleTextPaint
            )
            labelIndex++
            labelPointIndex += POINTS_PER_LABEL
        }

        // The text box can reach past the needle base on small screens and large fonts.
        canvas.save()
        canvas.clipOutRect(readoutBounds)
        canvas.rotate(
            ARC_START_DEGREES + ARC_SWEEP_DEGREES * renderedNeedleFraction,
            centerX,
            centerY,
        )
        drawNeedle(canvas)
        canvas.restore()

        // 6. Digital Speed ("0") and Unit ("km/h") comfortably below scale labels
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

        val textSizes = ClassicSpeedometerTextSizes.resolve(radius, density, resources.displayMetrics.scaledDensity)
        compassTextPaint.textSize = textSizes.compassPx
        compassNorthPaint.textSize = textSizes.northPx
        scaleTextPaint.textSize = textSizes.scalePx
        valueTextPaint.textSize = textSizes.valuePx
        unitTextPaint.textSize = textSizes.unitPx
        hubRadius = radius * HUB_RADIUS_FRACTION

        unitBaseline = h - paddingBottom - ceil(unitTextPaint.descent()) - density
        val digitBounds = Rect()
        valueTextPaint.getTextBounds("0123456789-", 0, 11, digitBounds)
        // Digits have no descenders: reserve their ink, rather than unused font leading.
        valueBaseline = unitBaseline + unitTextPaint.ascent() - 4f * density - digitBounds.bottom
        val topScaleBottom = centeredBaseline(centerY - radius * SPEED_LABEL_RADIUS_FRACTION, scaleTextPaint) + scaleTextPaint.descent()
        showScaleLabels = valueBaseline + digitBounds.top >= topScaleBottom + 4f * density
        compassTextBaselineOffset = (compassTextPaint.ascent() + compassTextPaint.descent()) / 2f
        compassNorthBaselineOffset = (compassNorthPaint.ascent() + compassNorthPaint.descent()) / 2f
        val labelHalfHeight = maxOf(compassTextPaint.descent() - compassTextPaint.ascent(),
            compassNorthPaint.descent() - compassNorthPaint.ascent()) / 2f
        compassLabelHalfFov = ClassicCompassTapeResolver.labelHalfFov(radius * .90f,
            centerY - (valueBaseline + digitBounds.top - 4f * density - labelHalfHeight))
        updateReadoutBounds()
        rebuildSpeedTicks()
        rebuildSpeedLabels()
        rebuildNeedle()
        rebuildZenithPointer(density)
    }

    private fun stepAnimations() {
        if (!speedAnimActive && !bearingAnimActive) return
        if (!canAnimate()) {
            stopMotion()
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        var needsMore = false
        if (speedAnimActive) {
            val t = ((now - speedAnimStartMs).toFloat() / speedAnimDurationMs).coerceIn(0f, 1f)
            val eased = UiMotionInterpolators.automotive.getInterpolation(t)
            renderedNeedleFraction = if (t >= 1f) {
                speedAnimActive = false
                speedToFraction
            } else {
                needsMore = true
                speedFromFraction + (speedToFraction - speedFromFraction) * eased
            }
        }
        if (bearingAnimActive) {
            val t = ((now - bearingAnimStartMs).toFloat() / 280f).coerceIn(0f, 1f)
            val eased = UiMotionInterpolators.automotive.getInterpolation(t)
            renderedBearing = if (t >= 1f) {
                bearingAnimActive = false
                bearingToDeg
            } else {
                needsMore = true
                ClassicCompassTapeResolver.interpolate(bearingFromDeg, bearingToDeg, eased)
            }
        }
        if (needsMore) frameScheduler.request()
    }

    private fun updateReadoutBounds() {
        val margin = 2f * resources.displayMetrics.density
        val halfWidth = maxOf(valueTextPaint.measureText(displayText), unitTextPaint.measureText(unitText)) / 2f + margin
        readoutBounds.set(centerX - halfWidth, valueBaseline + valueTextPaint.ascent() - margin,
            centerX + halfWidth, (height - paddingBottom).toFloat())
    }

    private fun drawNeedle(canvas: Canvas) {
        canvas.drawPath(needlePath, needlePaint)
    }

    private fun drawZenithPointer(canvas: Canvas) {
        canvas.drawPath(zenithPointerPath, zenithPointerPaint)
    }

    private fun drawCompassTape(canvas: Canvas, bearing: Float) {
        val outerRadius = radius * COMPASS_RADIUS_FRACTION
        val tickMajorInner = outerRadius - radius * 0.024f
        val tickMinorInner = outerRadius - radius * 0.014f
        val labelRadius = radius * 0.90f

        // Every third tick and its label share a projection.
        for (tick in 0 until 36) {
            val delta = ClassicCompassTapeResolver.deltaDegrees(tick * 10f, bearing)
            ClassicCompassTapeResolver.project(delta) { cosA, sinA, alpha ->
                if (alpha == 0) return@project
                val major = tick % 3 == 0
                val innerR = if (major) tickMajorInner else tickMinorInner
                compassTickPaint.alpha = alpha
                canvas.drawLine(
                    centerX + cosA * outerRadius,
                    centerY + sinA * outerRadius,
                    centerX + cosA * innerR,
                    centerY + sinA * innerR,
                    compassTickPaint
                )
                if (!major || ClassicCompassTapeResolver.labelAlpha(delta, compassLabelHalfFov) == 0) return@project
                val marker = ClassicCompassTapeResolver.MARKERS[tick / 3]
                val textX = centerX + cosA * labelRadius
                val textY = centerY + sinA * labelRadius
                val targetPaint = if (marker.isNorth) compassNorthPaint else compassTextPaint
                targetPaint.alpha = 255
                val baseline = textY - if (marker.isNorth) compassNorthBaselineOffset else compassTextBaselineOffset
                canvas.drawText(marker.label, textX, baseline, targetPaint)
            }
        }
    }

    private fun rebuildZenithPointer(density: Float) {
        val pointerSize = 4.5f * density
        val topY = paddingTop.toFloat()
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
            speedLabelPoints[pointIndex + 1] = min(centeredBaseline(textCenterY, scaleTextPaint), height - paddingBottom - scaleTextPaint.descent())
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
        stopMotion()
        frameScheduler.cancel()
        motionVisible = false
    }

    private companion object {
        private const val PREVIEW_SPEED_KMH = 56

        private const val ARC_START_DEGREES = 180f
        private const val ARC_SWEEP_DEGREES = 180f
        private const val TICK_COUNT = 19
        private const val TICK_DEGREES = ARC_SWEEP_DEGREES / (TICK_COUNT - 1)
        private const val SCALE_LABELS_COUNT = 3
        private const val LABEL_DEGREES = ARC_SWEEP_DEGREES / (SCALE_LABELS_COUNT - 1)
        private const val POINTS_PER_TICK = 4
        private const val POINTS_PER_LABEL = 2

        private const val DIAL_RADIUS_FRACTION = 0.94f
        private const val COMPASS_RADIUS_FRACTION = 0.98f
        private const val DIAL_BOTTOM_INSET_FRACTION = 0.08f
        private const val SPEED_ARC_FRACTION = 0.82f
        private const val SPEED_LABEL_RADIUS_FRACTION = 0.68f

        private const val ARC_STROKE_FRACTION = 0.020f
        private const val TICK_STROKE_FRACTION = 0.014f
        private const val MAJOR_TICK_FRACTION = 0.09f
        private const val MINOR_TICK_FRACTION = 0.045f

        private const val NEEDLE_LENGTH_FRACTION = 0.64f
        private const val NEEDLE_TAIL_FRACTION = 0.09f
        private const val NEEDLE_BASE_HALF_WIDTH_FRACTION = 0.026f
        private const val HUB_RADIUS_FRACTION = 0.040f

        private const val TRACK_COLOR = 0x55FFFFFF
        private const val TICK_COLOR = 0xEEFFFFFF.toInt()
        private const val SCALE_TEXT_COLOR = 0xFFFFFFFF.toInt()
        private const val UNIT_TEXT_COLOR = 0xFFFFFFFF.toInt()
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
