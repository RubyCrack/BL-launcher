package com.ruben.launcherruby.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.ui.common.UiTypography
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import com.ruben.launcherruby.ui.home.dashboard.GaugeThresholds
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Stateful interpolation & peak-hold dynamics for [AngularTachoView].
 * Mutates internal primitive fields in place so [AngularTachoView.onDraw] allocates zero objects.
 */
internal class TachoDynamics(private val maxRpm: Float = GaugeThresholds.RPM_MAX.toFloat()) {
    companion object {
        const val SNAP_THRESHOLD = 4f
        private const val LERP_TAU_SEC = 0.058f
        private const val MIN_ALPHA = 0.08f
        private const val MAX_ALPHA = 0.72f
        const val PEAK_HOLD_MS = 1_100L
        const val PEAK_DECAY_RPM_PER_SEC = 1_150f
        const val PEAK_MIN_RPM = 100f

        fun stepDisplayRpm(current: Float, target: Float, dtNs: Long): Float {
            val diff = target - current
            if (abs(diff) <= SNAP_THRESHOLD) return target
            val dtSec = (dtNs / 1_000_000_000f).coerceIn(0.001f, 0.064f)
            val alpha = (1f - exp(-dtSec / LERP_TAU_SEC)).coerceIn(MIN_ALPHA, MAX_ALPHA)
            val next = current + diff * alpha
            return if (abs(target - next) <= SNAP_THRESHOLD) target else next
        }

        fun stepPeakRpm(
            currentPeak: Float,
            displayRpm: Float,
            holdElapsedMs: Long,
            dtNs: Long
        ): Float {
            if (displayRpm >= currentPeak) return displayRpm
            if (holdElapsedMs < PEAK_HOLD_MS) return currentPeak
            val dtSec = (dtNs / 1_000_000_000f).coerceIn(0.001f, 0.064f)
            val next = currentPeak - PEAK_DECAY_RPM_PER_SEC * dtSec
            val clamped = maxOf(displayRpm, next)
            return if (clamped <= PEAK_MIN_RPM && displayRpm <= PEAK_MIN_RPM) 0f else clamped
        }
    }

    var targetRpm: Float = 0f
        private set
    var displayRpm: Float = 0f
        private set
    var peakRpm: Float = 0f
        private set
    private var realRpm = 0f
    private var sweepTarget = false
    private var peakHoldStartMs: Long = 0L
    private var lastFrameTimeNs: Long = 0L

    var displayChanged: Boolean = false
        private set
    var peakChanged: Boolean = false
        private set
    var needsNextFrame: Boolean = false
        private set
    var shouldSchedulePeakWake: Boolean = false
        private set
    var shouldCancelPeakWake: Boolean = false
        private set

    fun setTarget(rpm: Int, nowMs: Long, animate: Boolean, trackPeak: Boolean): Boolean {
        val clamped = rpm.toFloat().coerceIn(0f, maxRpm)
        if (clamped == targetRpm && sweepTarget == !trackPeak &&
            (animate || (displayRpm == clamped && peakRpm <= clamped))) {
            return false
        }
        val prevDisplay = displayRpm
        val prevPeak = peakRpm
        val wasAtPeak = trackPeak && realRpm >= peakRpm && peakRpm > PEAK_MIN_RPM
        targetRpm = clamped
        sweepTarget = !trackPeak
        if (trackPeak) realRpm = clamped
        shouldSchedulePeakWake = false
        shouldCancelPeakWake = false

        if (trackPeak) {
            if (clamped >= peakRpm) {
                peakRpm = clamped
                peakHoldStartMs = nowMs
                shouldCancelPeakWake = true
            } else if (!animate) {
                peakRpm = clamped
                shouldCancelPeakWake = true
            } else if (wasAtPeak) {
                peakHoldStartMs = nowMs
                shouldSchedulePeakWake = true
            }
        } else if (!animate && peakRpm > clamped) {
            peakRpm = clamped
            shouldCancelPeakWake = true
        }

        if (!animate) {
            displayRpm = clamped
            lastFrameTimeNs = 0L
        }
        displayChanged = displayRpm != prevDisplay
        peakChanged = peakRpm != prevPeak
        return true
    }

    fun snapDisabled(): Boolean {
        val prevDisplay = displayRpm
        val prevPeak = peakRpm
        if (displayRpm != targetRpm) displayRpm = targetRpm
        if (peakRpm > targetRpm) peakRpm = targetRpm
        displayChanged = displayRpm != prevDisplay
        peakChanged = peakRpm != prevPeak
        if (!displayChanged && !peakChanged) return false
        lastFrameTimeNs = 0L
        needsNextFrame = false
        shouldSchedulePeakWake = false
        shouldCancelPeakWake = peakChanged
        return true
    }

    fun stepFrame(nowMs: Long, nowNs: Long) {
        val dtNs = if (lastFrameTimeNs == 0L) 16_000_000L
        else (nowNs - lastFrameTimeNs).coerceAtMost(64_000_000L)
        lastFrameTimeNs = nowNs

        val prevDisplay = displayRpm
        val prevPeak = peakRpm
        val nextDisplay = stepDisplayRpm(prevDisplay, targetRpm, dtNs)
        val displayActive = nextDisplay != targetRpm
        val holdElapsedMs = (nowMs - peakHoldStartMs).coerceAtLeast(0L)
        val nextPeak = if (prevPeak > nextDisplay && prevPeak > PEAK_MIN_RPM) {
            stepPeakRpm(prevPeak, nextDisplay, holdElapsedMs, dtNs)
        } else {
            prevPeak
        }
        val peakDecaying = nextPeak > nextDisplay && nextPeak > PEAK_MIN_RPM && holdElapsedMs >= PEAK_HOLD_MS

        displayRpm = nextDisplay
        peakRpm = nextPeak
        displayChanged = nextDisplay != prevDisplay
        peakChanged = nextPeak != prevPeak
        needsNextFrame = displayActive || peakDecaying
        if (!needsNextFrame) lastFrameTimeNs = 0L
    }

    fun onPeakDecayWake(): Boolean {
        if (peakRpm <= displayRpm || peakRpm <= PEAK_MIN_RPM) return false
        lastFrameTimeNs = 0L
        return true
    }

    fun alignDisplay(rpm: Float) {
        displayRpm = rpm.coerceIn(0f, maxRpm)
    }

    fun reset() {
        targetRpm = realRpm
        sweepTarget = false
        displayRpm = targetRpm
        peakRpm = targetRpm
        lastFrameTimeNs = 0L
        displayChanged = true
        peakChanged = true
        needsNextFrame = false
        shouldSchedulePeakWake = false
        shouldCancelPeakWake = true
    }
}

/**
 * AngularTachoView — Audi RS inspired tachometer calibrated via [GaugeThresholds].
 * Precomputes geometry, zone gradients, and normal-aligned tick arrays in [onSizeChanged]
 * so [onDraw] performs zero allocations, zero path/shader creation, and zero Handler calls.
 */
class AngularTachoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // ── Motor (C4 1.6 HDi) — constantes de escala desde GaugeThresholds ──
    companion object {
        private const val MAX_RPM     = GaugeThresholds.RPM_MAX.toFloat()
        private const val REDLINE_RPM = GaugeThresholds.RPM_REDLINE.toFloat()
        private const val YELLOW_RPM  = GaugeThresholds.RPM_YELLOW.toFloat()

        private val MAJOR_MARKS = intArrayOf(1000, 2000, 3000, 4000, 5000)
        private val MINOR_MARKS = intArrayOf(
            250, 500, 750, 1250, 1500, 1750, 2250, 2500,
            2750, 3250, 3500, 3750, 4250, 4500, 4750
        )

        private const val COLOR_TRACK       = 0x2AFFFFFF
        private const val COLOR_WHITE       = Color.WHITE
        private const val COLOR_RED_SOLID   = 0xFFE53935.toInt()
        private const val COLOR_RED_ZONE    = 0x66E53935
        private const val COLOR_YELLOW      = 0xFFFFC107.toInt()
        private const val COLOR_YELLOW_ZONE = 0x44FFC107
        private const val COLOR_LABEL       = 0xAAFFFFFF.toInt()
        private const val COLOR_SUB         = 0x88FFFFFF.toInt()

        private const val LABEL_A = (COLOR_LABEL ushr 24) and 0xFF
        private const val LABEL_R = (COLOR_LABEL ushr 16) and 0xFF
        private const val LABEL_G = (COLOR_LABEL ushr 8)  and 0xFF
        private const val LABEL_B =  COLOR_LABEL          and 0xFF
    }

    // ── Estado ───────────────────────────────────────────────────────────
    private val dynamics = TachoDynamics(MAX_RPM)
    private var rpmTarget  = 0f
    private var rpmDisplay = 0f
    private var rpmPeak    = 0f
    private var frameIntervalMs: Long? = ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
    private val frameScheduler = ViewFrameScheduler(this, frameIntervalMs, ::canRender)

    private var peakAlpha = 0

    var isNeonGlowEnabled = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // ── Paths ─────────────────────────────────────────────────────────────
    private val pathTrack      = Path()
    private val pathFill       = Path()
    private val pathYellowZone = Path()
    private val pathRedZone    = Path()
    private val pathPeak       = Path()
    private var peakPathDirty  = true
    private var fillPathDirty  = true
    private var lastFillLen    = 0f

    private val measureMain = PathMeasure()

    // ── Geometría precalculada en buildGeometry ───────────────────────────
    private var glowRadius        = 0f
    private var peakHalfSegmentPx = 3f
    private var textSizeNormal    = 0f
    private var textSizeHighlight = 0f
    private var subTextX          = 0f
    private var subTextY          = 0f

    // Coordenadas de texto para MAJOR_MARKS (ya compensadas por normal y borde)
    private val majorLabelPos = Array(MAJOR_MARKS.size) { FloatArray(2) }
    // Buffers planos para canvas.drawLines() sin asignaciones ni bucles por tick en onDraw()
    private val minorTickLines = FloatArray(MINOR_MARKS.size * 4)
    private val majorTickLines = FloatArray(MAJOR_MARKS.size * 4)
    private var majorBaseFloatCount   = 0
    private var majorYellowFloatCount = 0
    private var majorRedFloatCount    = 0

    private var glowShaderWhite:  RadialGradient? = null
    private var glowShaderYellow: RadialGradient? = null
    private var glowShaderRed:    RadialGradient? = null
    private val posTip = FloatArray(2)

    private val majorColors = IntArray(MAJOR_MARKS.size)
    private val majorLabels = Array(MAJOR_MARKS.size) { (MAJOR_MARKS[it] / 1000).toString() }

    // ── Paints ────────────────────────────────────────────────────────────
    private val paintTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_TRACK
    }
    private val paintSharp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val paintGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val paintYellowZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_YELLOW_ZONE
    }
    private val paintRedZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_RED_ZONE
    }
    private val paintPeak = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        color = COLOR_WHITE; strokeWidth = 2f
    }
    private val paintPeakGlow1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_WHITE
    }
    private val paintPeakGlow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_WHITE
    }
    private val paintTickMinor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_TRACK
    }
    private val paintTickMajorLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_LABEL
    }
    private val paintTickMajorYellow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_YELLOW
    }
    private val paintTickMajorRed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_RED_SOLID
    }

    private val paintNumberNormal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; color = COLOR_LABEL; typeface = UiTypography.condensedBold
    }
    private val paintNumberHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = UiTypography.condensedBold
    }

    private val paintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT; color = COLOR_SUB; typeface = UiTypography.condensedBold
    }

    // ── Animadores ────────────────────────────────────────────────────────
    private var motionActive = true
    private var motionVisible = false
    private var calibrationStarted = false
    // Once real RPM arrive, zero is a real reading rather than permission for calibration/demo.
    private var demoAllowed = true
    // Only run the infinite demo loop when explicitly requested (e.g. UI showcase/tests), never on idle 0 RPM.
    private var demoRequested = false

    private val smoothInterpolator = UiMotionInterpolators.automotive

    private val calibrationAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration     = 1800L
        interpolator = smoothInterpolator
        addUpdateListener {
            if (!canAnimate()) { syncMotionVisibility(); return@addUpdateListener }
            val f = it.animatedFraction
            rpmDisplay = (if (f <= 0.5f) f * 2f else (1f - f) * 2f) * MAX_RPM
            fillPathDirty = true
            frameScheduler.request()
        }
    }

    private var demoAnimator: ValueAnimator? = null
    private var demoActive = false

    private val peakDecayWakeRunnable = Runnable {
        if (canAnimate() && dynamics.onPeakDecayWake()) {
            frameScheduler.request()
        }
    }

    private val demoModeRunnable = Runnable {
        if (canAnimate() && demoRequested && demoAllowed && rpmTarget == 0f) {
            startDemoMode()
        }
    }

    private val demoStartRunnable = Runnable {
        if (canAnimate() && demoAllowed && rpmTarget == 0f) {
            runCalibration()
        }
    }

    private fun runCalibration() {
        if (!canAnimate() || !demoAllowed) return
        calibrationStarted = true
        calibrationAnimator.cancel()
        calibrationAnimator.start()
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setRpm(rpm: Int) = applyRpm(rpm, trackPeak = true)

    fun renderSweep(rpm: Int) = applyRpm(rpm, trackPeak = false)

    private fun applyRpm(rpm: Int, trackPeak: Boolean) {
        if (rpm > 0 && (demoActive || calibrationAnimator.isRunning)) {
            dynamics.alignDisplay(rpmDisplay)
        }
        val animate = canAnimate()
        if (!dynamics.setTarget(rpm, SystemClock.elapsedRealtime(), animate, trackPeak)) return
        syncRpmFields()

        if (dynamics.shouldCancelPeakWake) {
            removeCallbacks(peakDecayWakeRunnable)
        } else if (dynamics.shouldSchedulePeakWake) {
            schedulePeakDecayWake(TachoDynamics.PEAK_HOLD_MS)
        }
        if (dynamics.peakChanged) {
            updatePeakAlpha()
            peakPathDirty = true
        }
        if (dynamics.displayChanged) {
            fillPathDirty = true
        }

        if (rpm > 0) {
            demoAllowed = false
            demoRequested = false
            removeCallbacks(demoStartRunnable)
            removeCallbacks(demoModeRunnable)
            stopDemoMode()
            calibrationAnimator.cancel()
        }
        frameScheduler.request()
    }

    private fun syncRpmFields() {
        rpmTarget = dynamics.targetRpm
        rpmDisplay = dynamics.displayRpm
        rpmPeak = dynamics.peakRpm
    }

    private fun schedulePeakDecayWake(delayMs: Long) {
        removeCallbacks(peakDecayWakeRunnable)
        if (canAnimate() && rpmPeak > 100f) {
            postDelayed(peakDecayWakeRunnable, delayMs)
        }
    }

    private fun updatePeakAlpha() {
        peakAlpha = (110 * (rpmPeak / MAX_RPM)).toInt().coerceIn(45, 170)
        paintPeak.alpha = peakAlpha
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    fun setMotionActive(active: Boolean) {
        motionActive = active
        syncMotionVisibility()
        if (active && !motionVisible) frameScheduler.request()
    }

    fun setThermalLevel(level: ThermalLevel) {
        val interval = ThermalRenderBudget.intervalMs(level)
        if (frameIntervalMs == interval) return
        frameIntervalMs = interval
        syncMotionVisibility()
        frameScheduler.updateInterval(interval)
    }

    private fun canRender(): Boolean =
        motionActive && isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun canAnimate(): Boolean = canRender() && frameIntervalMs != null && ValueAnimator.areAnimatorsEnabled()

    private fun resetMotionState() {
        frameScheduler.cancel()
        removeCallbacks(demoStartRunnable)
        removeCallbacks(demoModeRunnable)
        removeCallbacks(peakDecayWakeRunnable)
        stopDemoMode()
        calibrationAnimator.cancel()
        dynamics.reset()
        syncRpmFields()
        updatePeakAlpha()
        fillPathDirty = true
        peakPathDirty = true
    }

    private fun syncMotionVisibility() {
        val visible = canAnimate()
        if (visible == motionVisible) return
        motionVisible = visible
        resetMotionState()
        if (visible) {
            frameScheduler.request()
            if (demoAllowed && rpmTarget == 0f) {
                if (demoRequested) postDelayed(demoModeRunnable, 2_000L)
                else if (!calibrationStarted) postDelayed(demoStartRunnable, 1_200L)
            }
        }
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

    override fun onDetachedFromWindow() {
        motionVisible = false
        resetMotionState()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        buildGeometry(w, h)
        peakPathDirty = true
        fillPathDirty = true
    }

    // ─────────────────────────────────────────────────────────────────────
    // Geometría — ejecutada UNA vez por onSizeChanged
    // ─────────────────────────────────────────────────────────────────────

    private fun buildGeometry(w: Int, h: Int) {
        val d = resources.displayMetrics.density
        val scale = minOf(w / (320f * d), h / (200f * d)).coerceIn(0.60f, 1.35f)
        val s = d * scale

        glowRadius = 16f * s
        peakHalfSegmentPx = 3f * s

        val sharpW = 4.8f * s
        val trackW = 4.4f * s
        paintTrack.strokeWidth      = trackW
        paintSharp.strokeWidth      = sharpW
        paintYellowZone.strokeWidth = trackW
        paintRedZone.strokeWidth    = trackW
        paintPeak.strokeWidth       = 2.2f * s
        paintTickMinor.strokeWidth       = 1.8f * s
        paintTickMajorLabel.strokeWidth  = 3.4f * s
        paintTickMajorYellow.strokeWidth = 3.4f * s
        paintTickMajorRed.strokeWidth    = 3.6f * s

        textSizeNormal    = 22f * s
        textSizeHighlight = 26f * s

        paintNumberNormal.textSize    = textSizeNormal
        paintNumberHighlight.textSize = textSizeHighlight
        paintSub.textSize             = 12f * s

        glowShaderWhite = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(Color.argb(180, 255, 255, 255), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        glowShaderYellow = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(Color.argb(185, 255, 193, 7), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        glowShaderRed = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(Color.argb(205, 229, 57, 53), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )

        // Geometría Audi RS adaptada al tamaño del contenedor (perf o card)
        val padX = 20f * s
        val topM = 46f * s
        val botM = 18f * s
        val pt1x = padX;      val pt1y = h - botM
        val pt2x = w * 0.35f; val pt2y = topM
        val pt3x = w * 0.75f; val pt3y = topM
        val pt4x = w - padX;  val pt4y = topM + 26f * s

        val r = 12f * s
        val len1 = hypot(pt1x - pt2x, pt1y - pt2y)
        val c1sX = pt2x + (pt1x - pt2x) / len1 * r
        val c1sY = pt2y + (pt1y - pt2y) / len1 * r
        val len2 = hypot(pt3x - pt2x, pt3y - pt2y)
        val c1eX = pt2x + (pt3x - pt2x) / len2 * r
        val c1eY = pt2y + (pt3y - pt2y) / len2 * r
        val c2sX = pt3x + (pt2x - pt3x) / len2 * r
        val c2sY = pt3y + (pt2y - pt3y) / len2 * r
        val len3 = hypot(pt4x - pt3x, pt4y - pt3y)
        val c2eX = pt3x + (pt4x - pt3x) / len3 * r
        val c2eY = pt3y + (pt4y - pt3y) / len3 * r

        pathTrack.reset()
        pathTrack.moveTo(pt1x, pt1y)
        pathTrack.lineTo(c1sX, c1sY)
        pathTrack.quadTo(pt2x, pt2y, c1eX, c1eY)
        pathTrack.lineTo(c2sX, c2sY)
        pathTrack.quadTo(pt3x, pt3y, c2eX, c2eY)
        pathTrack.lineTo(pt4x, pt4y)

        measureMain.setPath(pathTrack, false)
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        val yellowStartLen = totalLen * (YELLOW_RPM / MAX_RPM)
        val redStartLen = totalLen * (REDLINE_RPM / MAX_RPM)

        pathYellowZone.reset()
        measureMain.getSegment(yellowStartLen, redStartLen, pathYellowZone, true)

        pathRedZone.reset()
        measureMain.getSegment(redStartLen, totalLen, pathRedZone, true)

        val tmpPos = FloatArray(2)
        val tmpTan = FloatArray(2)

        // Gradiente progresivo precomputado (blanco -> ámbar -> rojo) sin trabajo por frame
        measureMain.getPosTan(yellowStartLen, tmpPos, null)
        val yellowX = tmpPos[0]
        measureMain.getPosTan(redStartLen, tmpPos, null)
        val redX = tmpPos[0]
        val span = (pt4x - pt1x).coerceAtLeast(1f)
        val yellowStartStop = ((yellowX - pt1x) / span - 0.08f).coerceIn(0.05f, 0.88f)
        val yellowStop = ((yellowX - pt1x) / span).coerceIn(yellowStartStop + 0.01f, 0.93f)
        val redStop = ((redX - pt1x) / span).coerceIn(yellowStop + 0.01f, 0.98f)
        paintSharp.shader = LinearGradient(
            pt1x, 0f, pt4x, 0f,
            intArrayOf(COLOR_WHITE, COLOR_WHITE, COLOR_YELLOW, COLOR_RED_SOLID),
            floatArrayOf(0f, yellowStartStop, yellowStop, redStop),
            Shader.TileMode.CLAMP
        )

        // Ticks menores (cada 250 RPM; múltiplos de 500 un poco más largos) empaquetados en FloatArray
        val tickQuarterLen = 4.0f * s
        val tickHalfLen    = 6.8f * s
        MINOR_MARKS.forEachIndexed { i, rpm ->
            measureMain.getPosTan(totalLen * rpm / MAX_RPM, tmpPos, tmpTan)
            val nx = tmpTan[1]
            val ny = -tmpTan[0]
            val len = if (rpm % 500 == 0) tickHalfLen else tickQuarterLen
            val base = i * 4
            minorTickLines[base]     = tmpPos[0]
            minorTickLines[base + 1] = tmpPos[1]
            minorTickLines[base + 2] = tmpPos[0] + nx * len
            minorTickLines[base + 3] = tmpPos[1] + ny * len
        }

        // Ticks mayores en un único buffer contiguo (base, yellow, red) y etiquetas alineadas por normal
        val tickMajorLen   = 11f * s
        val tickNumberDist = 22f * s
        val edgePad = (12f * s).coerceAtMost(w * 0.5f)
        var baseCount = 0
        var yellowCount = 0
        var redCount = 0
        MAJOR_MARKS.forEachIndexed { i, rpm ->
            measureMain.getPosTan(totalLen * rpm / MAX_RPM, tmpPos, tmpTan)
            val nx = tmpTan[1]
            val ny = -tmpTan[0]
            val x1 = tmpPos[0]
            val y1 = tmpPos[1]
            val base = i * 4
            majorTickLines[base]     = x1
            majorTickLines[base + 1] = y1
            majorTickLines[base + 2] = x1 + nx * tickMajorLen
            majorTickLines[base + 3] = y1 + ny * tickMajorLen

            when {
                rpm >= REDLINE_RPM -> redCount++
                rpm >= YELLOW_RPM  -> yellowCount++
                else               -> baseCount++
            }

            // Compensa baseline vertical en segmentos inclinados para mantener simetría visual
            val baselineOffset = (1f + ny) * textSizeNormal * 0.35f
            majorLabelPos[i][0] = (x1 + nx * tickNumberDist).coerceIn(edgePad, w - edgePad)
            majorLabelPos[i][1] = y1 + ny * tickNumberDist + baselineOffset
            majorColors[i] = barColor(rpm.toFloat())
        }
        majorBaseFloatCount   = baseCount * 4
        majorYellowFloatCount = yellowCount * 4
        majorRedFloatCount    = redCount * 4

        subTextX = w - 16f * s
        subTextY = h - 12f * s
    }

    private fun rebuildPeakPath() {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return
        val peakFrac = (rpmPeak / MAX_RPM).coerceIn(0f, 1f)
        val center = totalLen * peakFrac
        pathPeak.reset()
        measureMain.getSegment(
            (center - peakHalfSegmentPx).coerceAtLeast(0f),
            (center + peakHalfSegmentPx).coerceAtMost(totalLen),
            pathPeak, true
        )
        val baseStroke = paintPeak.strokeWidth
        paintPeakGlow1.strokeWidth = baseStroke * 3f
        paintPeakGlow1.alpha       = peakAlpha / 3
        paintPeakGlow2.strokeWidth = baseStroke * 1.5f
        paintPeakGlow2.alpha       = peakAlpha / 2
        peakPathDirty = false
    }

    private fun rebuildFillPath() {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return
        val fillLen = totalLen * (rpmDisplay / MAX_RPM).coerceIn(0f, 1f)
        if (fillLen == lastFillLen) { fillPathDirty = false; return }
        lastFillLen = fillLen
        pathFill.reset()
        if (fillLen > 1f) {
            measureMain.getSegment(0f, fillLen, pathFill, true)
            measureMain.getPosTan(fillLen, posTip, null)
        }
        fillPathDirty = false
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo — sin Handler, sin asignaciones, sin cálculos de geometría
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        if (canAnimate() && !calibrationAnimator.isRunning && !demoActive) {
            dynamics.stepFrame(
                nowMs = SystemClock.elapsedRealtime(),
                nowNs = SystemClock.elapsedRealtimeNanos()
            )
            syncRpmFields()
            if (dynamics.displayChanged) fillPathDirty = true
            if (dynamics.peakChanged) {
                updatePeakAlpha()
                peakPathDirty = true
            }
            if (dynamics.needsNextFrame) frameScheduler.request()
        } else if (!canAnimate() && dynamics.snapDisabled()) {
            removeCallbacks(peakDecayWakeRunnable)
            syncRpmFields()
            updatePeakAlpha()
            if (dynamics.displayChanged) fillPathDirty = true
            if (dynamics.peakChanged) peakPathDirty = true
        }

        if (fillPathDirty) rebuildFillPath()
        if (peakPathDirty) rebuildPeakPath()

        // 1 — Track base + zonas ámbar y roja
        canvas.drawPath(pathTrack,      paintTrack)
        canvas.drawPath(pathYellowZone, paintYellowZone)
        canvas.drawPath(pathRedZone,    paintRedZone)

        // 2 — Peak Hold
        drawPeak(canvas)

        // 3 — Barra de progreso con gradiente por zonas + glow en punta
        drawFillAndGlow(canvas)

        // 4 — Ticks menores (1 sola llamada drawLines)
        canvas.drawLines(minorTickLines, paintTickMinor)

        // 5 — Ticks mayores (slices por zona) + números dinámicos
        drawMajorTicks(canvas)

        // 6 — Subtítulo
        canvas.drawText("1/min x 1000", subTextX, subTextY, paintSub)
    }

    private fun drawPeak(canvas: Canvas) {
        if (rpmPeak <= 100f) return

        if (isNeonGlowEnabled) {
            canvas.drawPath(pathPeak, paintPeakGlow1)
            canvas.drawPath(pathPeak, paintPeakGlow2)
        }
        canvas.drawPath(pathPeak, paintPeak)
    }

    private fun drawFillAndGlow(canvas: Canvas) {
        if (lastFillLen <= 1f) return
        canvas.drawPath(pathFill, paintSharp)
        if (!isNeonGlowEnabled || glowShaderWhite == null) return

        paintGlow.shader = when {
            rpmDisplay >= REDLINE_RPM -> glowShaderRed
            rpmDisplay >= YELLOW_RPM  -> glowShaderYellow
            else                      -> glowShaderWhite
        }
        canvas.save()
        canvas.translate(posTip[0], posTip[1])
        canvas.drawCircle(0f, 0f, glowRadius, paintGlow)
        canvas.restore()
    }

    private fun drawMajorTicks(canvas: Canvas) {
        if (majorBaseFloatCount > 0) {
            canvas.drawLines(majorTickLines, 0, majorBaseFloatCount, paintTickMajorLabel)
        }
        if (majorYellowFloatCount > 0) {
            canvas.drawLines(majorTickLines, majorBaseFloatCount, majorYellowFloatCount, paintTickMajorYellow)
        }
        if (majorRedFloatCount > 0) {
            canvas.drawLines(
                majorTickLines,
                majorBaseFloatCount + majorYellowFloatCount,
                majorRedFloatCount,
                paintTickMajorRed
            )
        }

        for (i in MAJOR_MARKS.indices) {
            val x = majorLabelPos[i][0]
            val y = majorLabelPos[i][1]
            val dist = abs(MAJOR_MARKS[i].toFloat() - rpmDisplay)
            val highlightFrac = (1f - (dist / 1000f)).coerceIn(0f, 1f)

            if (highlightFrac > 0.1f) {
                paintNumberHighlight.color = interpolateColorFast(majorColors[i], highlightFrac)
                canvas.drawText(majorLabels[i], x, y, paintNumberHighlight)
            } else {
                canvas.drawText(majorLabels[i], x, y, paintNumberNormal)
            }
        }
    }

    private fun interpolateColorFast(colorEnd: Int, fraction: Float): Int {
        val endA = (colorEnd ushr 24) and 0xFF
        val endR = (colorEnd ushr 16) and 0xFF
        val endG = (colorEnd ushr 8)  and 0xFF
        val endB =  colorEnd          and 0xFF

        val a = (LABEL_A + (endA - LABEL_A) * fraction).toInt()
        val r = (LABEL_R + (endR - LABEL_R) * fraction).toInt()
        val g = (LABEL_G + (endG - LABEL_G) * fraction).toInt()
        val b = (LABEL_B + (endB - LABEL_B) * fraction).toInt()

        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun barColor(rpm: Float): Int = when {
        rpm >= REDLINE_RPM -> COLOR_RED_SOLID
        rpm >= YELLOW_RPM  -> COLOR_YELLOW
        else               -> COLOR_WHITE
    }

    private fun startDemoMode() {
        demoRequested = true
        if (!canAnimate() || !demoAllowed || rpmTarget != 0f || demoActive) return
        calibrationStarted = true
        demoActive = true
        demoAnimator = ValueAnimator.ofFloat(0f, 2500f, 1500f, 4800f, 800f).apply {
            duration     = 6_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = smoothInterpolator
            addUpdateListener {
                if (!canAnimate()) { syncMotionVisibility(); return@addUpdateListener }
                rpmDisplay = it.animatedValue as Float
                fillPathDirty = true
                frameScheduler.request()
            }
            start()
        }
    }

    private fun stopDemoMode() {
        if (!demoActive) return
        demoActive = false
        demoAnimator?.cancel()
        demoAnimator = null
    }
}
