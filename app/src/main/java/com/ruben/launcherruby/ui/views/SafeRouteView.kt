package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.features.maps.RadarPosition
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import com.ruben.launcherruby.core.diagnostics.recording.CombinedRecordingCoordinator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.ui.home.dashboard.SafeRouteRadarPresentation

class SafeRouteView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var radarAhead = false
    private var radarPresentation = SafeRouteRadarPresentation.resolve(
        status = RadarRuntimeStatus.DISABLED,
        radarTitle = null,
        radarDistance = null,
        radarAhead = false
    )
    private var radarPrimaryText = radarPresentation.primaryText
    private var radarSecondaryText = ""
    private var logBadgeState = SafeRouteLogBadgeState.resolve(false, false, false)
    private var rangeVisible = true
    private var rangeKm = UNKNOWN_RANGE_KM
    private var rangeText = "-- km"
    private var rangeTextWidth = 0f
    private var compact = false

    /**
     * Cuando es true, el toque solo alterna el registro (via [onLogBadgeClick]) si cae
     * sobre el badge LOG; el resto del panel se libera para que lo consuma el contenedor
     * (p. ej. el play/pause del cruise panel). Cuando es false se mantiene el gesto de
     * click en toda la vista (comportamiento actual del dashboard "card").
     */
    var badgeScopedLogToggle = false
    var onLogBadgeClick: (() -> Unit)? = null
    private var downInBadge = false

    private var density = resources.displayMetrics.density
    private var lightSurface = false
    private var drawnBadgeBounds = SafeRouteBadgeBounds.resolve(0f, 0f, density, compact = false)
    private var cachedTouchBounds: SafeRouteBadgeBounds? = null

    // ── Animation & State Feedback ───────────────────────────────────────
    private var motionActive = true
    private var thermalLevel = ThermalLevel.NORMAL
    private var currentBadgeColor = COLOR_IDLE
    private var badgeScale = 1f
    private var badgeColorAnimator: ValueAnimator? = null
    private var badgeScaleAnimator: ValueAnimator? = null

    private val paintTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintValue = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintStatus = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintSubDim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB_DIM
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintBadge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = COLOR_IDLE
    }
    private val paintRangeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = COLOR_SUB_DIM
    }
    private val paintRangeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = COLOR_RANGE
    }
    private val paintRangeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB_DIM
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintBadgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_PRIMARY_LIGHT
        typeface = Typeface.DEFAULT_BOLD
    }

    init {
        isClickable = true
        isFocusable = true
        updateRadarColors()
        updateRangeText()
        updateBadgePaintColor()
        updateContentDescription()
    }

    override fun performClick(): Boolean {
        val handled = super.performClick()
        if (!badgeScopedLogToggle) return handled
        onLogBadgeClick?.invoke()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bounds = cachedTouchBounds ?: SafeRouteBadgeBounds.resolve(
            width.toFloat(), height.toFloat(), density, compact,
            touchPadding = LOG_BADGE_TOUCH_PADDING_DP * density
        ).also { cachedTouchBounds = it }
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downInBadge = bounds.contains(event.x, event.y)
                if (downInBadge || !badgeScopedLogToggle) {
                    animateBadgePress(true)
                }
                if (badgeScopedLogToggle) return downInBadge
            }
            MotionEvent.ACTION_UP -> {
                val hit = bounds.contains(event.x, event.y)
                animateBadgePress(false)
                if (badgeScopedLogToggle) {
                    val wasDown = downInBadge
                    downInBadge = false
                    if (wasDown && hit) {
                        performClick()
                        return true
                    }
                    return false
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                downInBadge = false
                animateBadgePress(false)
            }
        }
        return super.onTouchEvent(event)
    }

    fun setMotionActive(active: Boolean) {
        if (motionActive == active) return
        motionActive = active
        if (!canAnimate()) {
            cancelBadgeAnimatorsAndSnap()
        }
    }

    fun setThermalLevel(level: ThermalLevel) {
        if (thermalLevel == level) return
        thermalLevel = level
        if (!canAnimate()) {
            cancelBadgeAnimatorsAndSnap()
        }
    }

    private fun canAnimate(): Boolean =
        motionActive &&
            isAttachedToWindow &&
            isShown &&
            windowVisibility == VISIBLE &&
            thermalLevel != ThermalLevel.HOT &&
            ValueAnimator.areAnimatorsEnabled()

    private fun cancelBadgeAnimatorsAndSnap(allowInvalidate: Boolean = true) {
        val colorAnim = badgeColorAnimator
        val hadRunningColor = colorAnim?.isRunning == true
        badgeColorAnimator = null
        colorAnim?.cancel()

        val scaleAnim = badgeScaleAnimator
        val hadRunningScale = scaleAnim?.isRunning == true
        badgeScaleAnimator = null
        scaleAnim?.cancel()

        val targetColor = resolveBadgeColor(logBadgeState.tone)
        val changed = hadRunningColor || hadRunningScale ||
            currentBadgeColor != targetColor || badgeScale != 1f
        currentBadgeColor = targetColor
        badgeScale = 1f
        updateBadgePaintColor()
        if (allowInvalidate && changed && isAttachedToWindow) {
            invalidate()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (!canAnimate()) {
            cancelBadgeAnimatorsAndSnap()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!canAnimate()) {
            cancelBadgeAnimatorsAndSnap()
        }
    }

    private fun animateBadgePress(pressed: Boolean) {
        val prevScaleAnim = badgeScaleAnimator
        badgeScaleAnimator = null
        prevScaleAnim?.cancel()
        val target = if (pressed) 0.90f else 1f
        if (!canAnimate()) {
            if (badgeScale != 1f) {
                badgeScale = 1f
                invalidate()
            }
            return
        }
        val startScale = badgeScale
        badgeScaleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (pressed) 100L else 200L
            interpolator = UiMotionInterpolators.decelerate
            addUpdateListener { anim ->
                if (!canAnimate()) {
                    cancelBadgeAnimatorsAndSnap()
                    return@addUpdateListener
                }
                badgeScale = startScale + (target - startScale) * anim.animatedFraction
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (badgeScaleAnimator === animation) {
                        badgeScaleAnimator = null
                    }
                }
            })
            start()
        }
    }

    fun setData(
        radarTitle: String?,
        radarDistance: String?,
        radarAhead: Boolean,
        canLogActive: Boolean,
        perfLogActive: Boolean = false,
        rangeKm: Int = UNKNOWN_RANGE_KM,
        fpsLogActive: Boolean = false,
        combinedPhase: CombinedRecordingCoordinator.Phase? = null
    ) {
        setData(
            radarTitle = radarTitle,
            radarDistance = radarDistance,
            radarAhead = radarAhead,
            radarStatus = if (radarTitle != null && radarDistance != null) RadarRuntimeStatus.READY else RadarRuntimeStatus.DISABLED,
            position = RadarPosition.FRESH,
            rangeKm = rangeKm,
            recordingBadge = SafeRouteLogBadgeState.resolve(canLogActive, perfLogActive, fpsLogActive, combinedPhase)
        )
    }

    internal fun setData(
        radarTitle: String?,
        radarDistance: String?,
        radarAhead: Boolean,
        radarStatus: RadarRuntimeStatus,
        position: RadarPosition,
        rangeKm: Int = UNKNOWN_RANGE_KM,
        recordingBadge: SafeRouteLogBadgeState = SafeRouteLogBadgeState.IDLE
    ) {
        val nextRadar = SafeRouteRadarPresentation.resolve(
            radarStatus, radarTitle, radarDistance, radarAhead, position
        )
        val nextBadgeState = recordingBadge
        val radarChanged = radarPresentation != nextRadar || this.radarAhead != radarAhead
        val rangeChanged = this.rangeKm != rangeKm
        if (!radarChanged && !rangeChanged && nextBadgeState == logBadgeState) return

        if (radarChanged) {
            radarPresentation = nextRadar
            this.radarAhead = radarAhead
            updateRadarText()
            updateRadarColors()
        }

        if (nextBadgeState != logBadgeState) {
            animateBadgeStateChange(nextBadgeState)
        }

        if (rangeChanged) {
            this.rangeKm = rangeKm
            updateRangeText()
        }
        updateContentDescription()
        invalidate()
    }

    private fun resolveBadgeColor(tone: SafeRouteLogBadgeState.Tone): Int = when (tone) {
        SafeRouteLogBadgeState.Tone.Active -> COLOR_ACTIVE
        SafeRouteLogBadgeState.Tone.Can -> COLOR_AHEAD
        SafeRouteLogBadgeState.Tone.Idle -> COLOR_IDLE
    }

    private fun updateBadgePaintColor() {
        paintBadge.color = currentBadgeColor
    }

    fun setLightSurface(light: Boolean) {
        if (lightSurface == light) return
        lightSurface = light
        val secondary = if (light) COLOR_SUB_LIGHT else COLOR_SUB
        val dim = if (light) COLOR_SUB_DIM_LIGHT else COLOR_SUB_DIM
        paintTitle.color = secondary
        paintSubDim.color = dim
        paintRangeStroke.color = dim
        updateRangeText()
        updateRadarColors()
        invalidate()
    }

    private fun updateRadarColors() {
        val primary = if (lightSurface) COLOR_PRIMARY_LIGHT else Color.WHITE
        val secondary = if (lightSurface) COLOR_SUB_LIGHT else COLOR_SUB
        val ahead = if (lightSurface) COLOR_AHEAD_LIGHT else COLOR_AHEAD
        paintValue.color = when {
            !radarPresentation.hasRadar -> secondary
            radarAhead -> ahead
            else -> primary
        }
        paintStatus.color = secondary
        paintSub.color = if (radarAhead) ahead else secondary
    }

    private fun animateBadgeStateChange(next: SafeRouteLogBadgeState) {
        val targetColor = resolveBadgeColor(next.tone)
        val prevColorAnim = badgeColorAnimator
        badgeColorAnimator = null
        prevColorAnim?.cancel()

        val prevScaleAnim = badgeScaleAnimator
        badgeScaleAnimator = null
        prevScaleAnim?.cancel()

        logBadgeState = next
        if (!canAnimate()) {
            currentBadgeColor = targetColor
            badgeScale = 1f
            updateBadgePaintColor()
            return
        }
        badgeColorAnimator = ValueAnimator.ofArgb(currentBadgeColor, targetColor).apply {
            duration = 260L
            addUpdateListener { anim ->
                if (!canAnimate()) {
                    cancelBadgeAnimatorsAndSnap()
                    return@addUpdateListener
                }
                currentBadgeColor = anim.animatedValue as Int
                updateBadgePaintColor()
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (badgeColorAnimator === animation) {
                        badgeColorAnimator = null
                    }
                }
            })
            start()
        }

        badgeScaleAnimator = ValueAnimator.ofFloat(1f, 1.14f, 1f).apply {
            duration = 320L
            interpolator = BADGE_OVERSHOOT_INTERPOLATOR
            addUpdateListener { anim ->
                if (!canAnimate()) {
                    cancelBadgeAnimatorsAndSnap()
                    return@addUpdateListener
                }
                badgeScale = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (badgeScaleAnimator === animation) {
                        badgeScaleAnimator = null
                    }
                }
            })
            start()
        }
    }

    fun setRangeVisible(visible: Boolean) {
        if (rangeVisible == visible) return
        rangeVisible = visible
        updateContentDescription()
        invalidate()
    }

    private fun updateRangeText() {
        val valid = hasValidRange()
        rangeText = if (valid) "$rangeKm km" else "-- km"
        rangeTextWidth = paintRangeText.measureText(rangeText)
        paintRangeFill.color = if (rangeKm <= RANGE_WARNING_KM) COLOR_IDLE else COLOR_RANGE
        paintRangeText.color = if (valid) {
            if (lightSurface) COLOR_PRIMARY_LIGHT else Color.WHITE
        } else {
            if (lightSurface) COLOR_SUB_DIM_LIGHT else COLOR_SUB_DIM
        }
    }

    private fun updateContentDescription() {
        val rangeDescription = if (rangeVisible && hasValidRange()) {
            "Autonomía $rangeKm kilómetros"
        } else {
            ""
        }
        contentDescription = radarPresentation.contentDescription(
            rangeDescription = rangeDescription,
            logDescription = logBadgeState.description,
            actionDescription = logBadgeState.actionDescription
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        density = resources.displayMetrics.density
        compact = h < 140f * density
        val subTextSize = if (compact) 10.5f * density else 12f * density
        paintTitle.textSize = if (compact) 11f * density else 12f * density
        paintValue.textSize = if (compact) 26f * density else (h * 0.17f).coerceIn(28f * density, 36f * density)
        paintStatus.textSize = if (compact) 13.5f * density else 18f * density
        paintSub.textSize = subTextSize
        paintSubDim.textSize = subTextSize
        paintRangeText.textSize = if (compact) 11f * density else 15f * density
        paintBadgeText.textSize = if (compact) 10f * density else 13.5f * density
        paintRangeStroke.strokeWidth = if (compact) 1.2f * density else 1.5f * density
        updateRadarText()
        updateRangeText()
        drawnBadgeBounds = SafeRouteBadgeBounds.resolve(w.toFloat(), h.toFloat(), density, compact)
        cachedTouchBounds = SafeRouteBadgeBounds.resolve(
            w.toFloat(), h.toFloat(), density, compact,
            touchPadding = LOG_BADGE_TOUCH_PADDING_DP * density
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (compact) drawCompact(canvas) else drawLarge(canvas)
    }

    private fun drawCompact(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = density
        val cx = w * 0.42f          // bloque de radar centrado en el espacio que dejó la brújula
        val centerY = h * 0.56f

        canvas.drawText(radarPresentation.headerText, cx, 22f * d, paintTitle)

        if (radarPresentation.hasRadar) {
            canvas.drawText(radarPrimaryText, cx, centerY, paintValue)
            canvas.drawText(if (radarAhead) "▲ DELANTE" else "CERCANO", cx, centerY + 15f * d, paintSub)
            canvas.drawText(radarSecondaryText, cx, centerY + 29f * d, paintSubDim)
        } else {
            canvas.drawText(radarPrimaryText, cx, centerY, paintStatus)
        }

        drawBadge(canvas)
        drawRange(canvas, w * 0.80f, centerY + 28f * d)
    }

    private fun drawLarge(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = density
        val cx = w * 0.5f

        val titleY = (h * 0.11f).coerceIn(18f * d, 24f * d)
        canvas.drawText(radarPresentation.headerText, cx, titleY, paintTitle)

        if (radarPresentation.hasRadar) {
            val subY = (h * 0.28f).coerceIn(44f * d, 58f * d)
            canvas.drawText(if (radarAhead) "▲ RADAR DELANTE" else "RADAR CERCANO", cx, subY, paintSub)

            val valY = (h * 0.45f).coerceIn(72f * d, 96f * d)
            canvas.drawText(radarPrimaryText, cx, valY, paintValue)

            val titleDescY = (h * 0.57f).coerceIn(92f * d, 122f * d)
            canvas.drawText(radarSecondaryText, cx, titleDescY, paintSubDim)
        } else {
            val valY = (h * 0.42f).coerceIn(68f * d, 92f * d)
            canvas.drawText(radarPrimaryText, cx, valY, paintStatus)
        }

        val rangeY = (h * 0.67f).coerceIn(108f * d, 146f * d)
        drawRange(canvas, cx, rangeY)
        drawBadge(canvas)
    }

    private fun drawRange(canvas: Canvas, centerX: Float, centerY: Float) {
        if (!rangeVisible) return
        val d = density
        val valid = hasValidRange()
        val batteryWidth = if (compact) 26f * d else 36f * d
        val batteryHeight = if (compact) 12f * d else 16f * d
        val capWidth = if (compact) 2.5f * d else 3.5f * d
        val gap = if (compact) 6f * d else 8f * d
        val textWidth = rangeTextWidth
        val totalWidth = batteryWidth + capWidth + gap + textWidth
        val left = centerX - totalWidth / 2f
        val top = centerY - batteryHeight / 2f
        val right = left + batteryWidth
        val bottom = top + batteryHeight
        val fillInset = if (compact) 2f * d else 3f * d
        val fillLevel = if (valid) (rangeKm / RANGE_VISUAL_FULL_KM).coerceIn(RANGE_VISUAL_MIN_FILL, 1f) else 0f

        canvas.drawRoundRect(left, top, right, bottom, 4f * d, 4f * d, paintRangeStroke)
        canvas.drawRoundRect(
            right + 1f * d,
            centerY - 4f * d,
            right + capWidth,
            centerY + 4f * d,
            2f * d,
            2f * d,
            paintRangeStroke
        )

        if (valid && fillLevel > 0f) {
            canvas.drawRoundRect(
                left + fillInset,
                top + fillInset,
                left + fillInset + (batteryWidth - fillInset * 2f) * fillLevel,
                bottom - fillInset,
                2f * d,
                2f * d,
                paintRangeFill
            )
        }

        canvas.drawText(rangeText, right + capWidth + gap + textWidth / 2f, centerY + 5.5f * d, paintRangeText)
    }

    private fun updateRadarText() {
        val viewWidth = width.toFloat()
        val maxWidth = if (viewWidth > 0f) {
            if (compact) {
                SafeRouteCompactTextLayout.resolve(viewWidth, height.toFloat(), density).maxWidth
            } else {
                viewWidth * 0.84f
            }
        } else {
            Float.MAX_VALUE
        }
        radarPrimaryText = if (radarPresentation.hasRadar) {
            radarPresentation.primaryText
        } else {
            val baseSize = if (compact) 13.5f * density else 18f * density
            val minSize = if (compact) 10.5f * density else 13f * density
            paintStatus.textSize = baseSize
            val measured = paintStatus.measureText(radarPresentation.primaryText)
            if (measured > maxWidth && measured > 0f && maxWidth < Float.MAX_VALUE) {
                paintStatus.textSize = (baseSize * (maxWidth / measured)).coerceIn(minSize, baseSize)
            }
            ellipsize(radarPresentation.primaryText, paintStatus, maxWidth)
        }
        radarSecondaryText = radarPresentation.secondaryText?.let { title ->
            ellipsize(title, paintSubDim, maxWidth)
        } ?: ""
    }

    private fun drawBadge(canvas: Canvas) {
        val bounds = drawnBadgeBounds
        val centerX = bounds.centerX
        val centerY = bounds.centerY
        val radius = bounds.halfHeight
        canvas.save()
        canvas.scale(badgeScale, badgeScale, centerX, centerY)
        canvas.drawRoundRect(
            centerX - bounds.halfWidth,
            centerY - bounds.halfHeight,
            centerX + bounds.halfWidth,
            centerY + bounds.halfHeight,
            radius,
            radius,
            paintBadge
        )
        canvas.drawText(logBadgeState.label, centerX, centerY + 5f * density, paintBadgeText)
        canvas.restore()
    }

    private fun hasValidRange(): Boolean =
        rangeKm in RANGE_MIN_KM..RANGE_MAX_KM

    /** Elipsis manual a ancho disponible: evita que un nombre largo se corte en seco. */
    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val puntos = "…"
        val anchoPuntos = paint.measureText(puntos)
        var fin = text.length
        while (fin > 0 && paint.measureText(text, 0, fin) + anchoPuntos > maxWidth) fin--
        return text.substring(0, fin) + puntos
    }

    override fun onDetachedFromWindow() {
        cancelBadgeAnimatorsAndSnap(allowInvalidate = false)
        super.onDetachedFromWindow()
    }

    private companion object {
        private val BADGE_OVERSHOOT_INTERPOLATOR = OvershootInterpolator(2.5f)
        private const val COLOR_SUB = 0xB3FFFFFF.toInt()      // 70% — contraste para sol
        private const val COLOR_SUB_DIM = 0x88FFFFFF.toInt()  // 53% — nombre del radar, secundario
        private const val COLOR_PRIMARY_LIGHT = 0xFF14181F.toInt()
        private const val COLOR_SUB_LIGHT = 0xCC14181F.toInt()
        private const val COLOR_SUB_DIM_LIGHT = 0x9914181F.toInt()
        private const val COLOR_AHEAD_LIGHT = 0xFFD84315.toInt()
        private const val COLOR_ACTIVE = 0xFF4CAF50.toInt()
        private const val COLOR_IDLE = 0xFFFF7043.toInt()
        private const val COLOR_AHEAD = 0xFFFFA726.toInt()    // ámbar: radar en tu camino
        private const val COLOR_RANGE = 0xFF64D2FF.toInt()
        private const val LOG_BADGE_TOUCH_PADDING_DP = 14f  // objetivo táctil mínimo 48dp en compacto
        private const val UNKNOWN_RANGE_KM = CarTelemetryManager.UNKNOWN_INT
        private const val RANGE_MIN_KM = 0
        private const val RANGE_MAX_KM = 2_000
        private const val RANGE_WARNING_KM = 80
        private const val RANGE_VISUAL_FULL_KM = 1_000f
        private const val RANGE_VISUAL_MIN_FILL = 0.08f
    }
}

/** Compact radar text envelope kept clear of the drawn LOG badge. */
internal data class SafeRouteCompactTextLayout(
    val centerX: Float,
    val left: Float,
    val right: Float,
    val maxWidth: Float
) {

    companion object {
        private const val BADGE_GAP_DP = 8f

        fun resolve(width: Float, height: Float, density: Float): SafeRouteCompactTextLayout {
            val centerX = width * 0.42f
            val badge = SafeRouteBadgeBounds.resolve(width, height, density, compact = true)
            val rightLimit = badge.centerX - badge.halfWidth - BADGE_GAP_DP * density
            val maxWidth = ((rightLimit - centerX) * 2f).coerceAtLeast(0f)
            return SafeRouteCompactTextLayout(
                centerX = centerX,
                left = centerX - maxWidth / 2f,
                right = centerX + maxWidth / 2f,
                maxWidth = maxWidth
            )
        }
    }
}
