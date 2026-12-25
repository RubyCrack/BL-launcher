package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.ui.common.UiTypography
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import com.ruben.launcherruby.ui.home.dashboard.GaugeThresholds
import kotlin.math.abs
import kotlin.math.hypot

/**
 * AngularTachoView — Audi RS inspired tachometer calibrated via [GaugeThresholds].
 * Precomputes geometry, zone shaders, and normal-aligned tick arrays in [onSizeChanged]
 * so [onDraw] performs zero heap allocations (posting wake/frame callbacks only when deadlines change).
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
        private const val MIN_FILL_CHANGE_PX = 2f

        // Must remain sorted ascending to match the base/yellow/red partition counts in buildTicks().
        private val MAJOR_MARKS = intArrayOf(1000, 2000, 3000, 4000, 5000)
        private val MINOR_MARKS = intArrayOf(
            250, 500, 750, 1250, 1500, 1750, 2250, 2500,
            2750, 3250, 3500, 3750, 4250, 4500, 4750
        )

        private const val COLOR_TRACK             = 0x2AFFFFFF
        private const val COLOR_WHITE             = Color.WHITE
        private const val COLOR_DARK_BAR          = 0xFF14181F.toInt()
        private const val COLOR_LIGHT_TRACK       = 0x24000000
        private const val COLOR_LIGHT_LABEL       = 0xFF4A5568.toInt()
        private const val COLOR_LIGHT_YELLOW      = 0xFF9A5B00.toInt()
        private const val COLOR_LIGHT_YELLOW_ZONE = 0x599A5B00
        private const val COLOR_LIGHT_RED         = 0xFFC62828.toInt()
        private const val COLOR_LIGHT_RED_ZONE    = 0x59C62828
        private const val COLOR_RED_SOLID         = 0xFFFF5252.toInt()
        private const val COLOR_RED_ZONE          = 0x66FF5252
        private const val COLOR_YELLOW            = 0xFFFFC107.toInt()
        private const val COLOR_YELLOW_ZONE       = 0x44FFC107
        private const val COLOR_LABEL             = 0xD9FFFFFF.toInt()
        private const val COLOR_SUB               = 0xCCFFFFFF.toInt()
    }

    // ── Estado ───────────────────────────────────────────────────────────
    private val dynamics = TachoDynamics(MAX_RPM)
    // Kept mirrored from dynamics.targetRpm for reflective assertions in existing dashboard tests.
    private var rpmTarget  = 0f
    private var rpmDisplay = 0f
    private var rpmPeak    = 0f
    private var thermalLevel = ThermalLevel.NORMAL
    private var minFrameIntervalMs = 0L
    private var frameIntervalMs: Long? = ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
    private val frameScheduler = ViewFrameScheduler(this, frameIntervalMs, ::canRender)

    private var lightSurface = false
    private var showSubText = true

    // Set before the view starts animating (e.g. Classic OBD live readout disables idle sweep).
    var allowStartupCalibration = true

    var isNeonGlowEnabled = true
        set(value) {
            if (field == value) return
            field = value
            if (value && !lightSurface && glowShaderWhite == null) rebuildSurfaceShaders()
            if (canRender()) frameScheduler.request()
        }

    // ── Paths ─────────────────────────────────────────────────────────────
    private val pathFullTrack  = Path()
    private val pathTrack      = Path()
    private val pathFill       = Path()
    private val pathYellowZone = Path()
    private val pathRedZone    = Path()
    private val pathPeak       = Path()
    private var peakPathDirty  = true
    private var fillPathDirty  = true
    private var lastFillLen    = -1f

    private val measureMain = PathMeasure()
    private val tmpPos = FloatArray(2)
    private val tmpTan = FloatArray(2)

    // ── Geometría precalculada en buildGeometry ───────────────────────────
    private var glowRadius        = 0f
    private var peakHalfSegmentPx = 3f
    private var textSizeNormal    = 0f
    private var textSizeHighlight = 0f
    private var subTextX          = 0f
    private var subTextY          = 0f
    private var gradStartX        = 0f
    private var gradEndX          = 0f
    private var yellowStartStop   = 0.5f
    private var yellowStop        = 0.6f
    private var redStop           = 0.8f

    private val majorLabelPos = Array(MAJOR_MARKS.size) { FloatArray(2) }
    private val minorTickLines = FloatArray(MINOR_MARKS.size * 4)
    private val majorTickLines = FloatArray(MAJOR_MARKS.size * 4)
    private var majorBaseFloatCount   = 0
    private var majorYellowFloatCount = 0
    private var majorRedFloatCount    = 0

    private var glowShaderWhite:  RadialGradient? = null
    private var glowShaderYellow: RadialGradient? = null
    private var glowShaderRed:    RadialGradient? = null
    private val posTip = FloatArray(2)

    private val majorColors = IntArray(MAJOR_MARKS.size) { barColor(MAJOR_MARKS[it].toFloat()) }
    private val majorLabels = Array(MAJOR_MARKS.size) { (MAJOR_MARKS[it] / 1000).toString() }

    // ── Paints ────────────────────────────────────────────────────────────
    private val paintTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_TRACK
    }
    private val paintSharp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val paintGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val paintYellowZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_YELLOW_ZONE
    }
    private val paintRedZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_RED_ZONE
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
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_TRACK
    }
    private val paintTickMajorLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_LABEL
    }
    private val paintTickMajorYellow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_YELLOW
    }
    private val paintTickMajorRed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; color = COLOR_RED_SOLID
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
    private var renderVisible = false
    private var calibrationStarted = false
    private var demoAllowed = true
    private var demoRequested = false

    private val smoothInterpolator = UiMotionInterpolators.automotive

    private val calibrationAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1_800L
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

    private var scheduledPeakWakeAtMs = 0L
    private val peakDecayWakeRunnable = Runnable {
        scheduledPeakWakeAtMs = 0L
        if (canAnimate()) frameScheduler.request() else syncMotionVisibility()
    }

    private val demoModeRunnable = Runnable {
        if (canAnimate() && demoRequested && demoAllowed && dynamics.targetRpm == 0f && !demoActive) {
            startDemoMode()
        }
    }

    private val demoStartRunnable = Runnable {
        if (canAnimate() && allowStartupCalibration && demoAllowed &&
            !demoActive && !calibrationStarted && dynamics.targetRpm == 0f) {
            runCalibration()
        }
    }

    private fun runCalibration() {
        if (!canAnimate() || !allowStartupCalibration || !demoAllowed || demoActive) return
        calibrationStarted = true
        calibrationAnimator.cancel()
        calibrationAnimator.start()
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setRpm(rpm: Int) = applyRpm(rpm, trackPeak = true)

    internal fun setClassicRpm(rpm: Int) {
        val length = measureMain.length
        val minVisualChangeRpm = if (length > 0f) MAX_RPM * MIN_FILL_CHANGE_PX / length else 0f
        applyRpm(rpm, trackPeak = true, minVisualChangeRpm = minVisualChangeRpm)
    }

    fun renderSweep(rpm: Int) = applyRpm(rpm, trackPeak = false)

    private fun applyRpm(rpm: Int, trackPeak: Boolean, minVisualChangeRpm: Float = 0f) {
        if (rpm > 0 && (demoActive || calibrationAnimator.isRunning)) {
            dynamics.alignDisplay(rpmDisplay)
        }
        val animate = canAnimate()
        if (!dynamics.setTarget(rpm, SystemClock.elapsedRealtime(), animate, trackPeak, minVisualChangeRpm)) return
        applyDynamicsFlags()
        if (!animate) cancelPeakDecayWake()

        if (rpm > 0 && (demoAllowed || demoRequested || demoActive || calibrationAnimator.isRunning)) {
            demoAllowed = false
            demoRequested = false
            removeCallbacks(demoStartRunnable)
            removeCallbacks(demoModeRunnable)
            stopDemoMode()
            calibrationAnimator.cancel()
        }
        frameScheduler.request()
    }

    private fun applyDynamicsFlags() {
        rpmTarget = dynamics.targetRpm
        rpmDisplay = dynamics.displayRpm
        rpmPeak = dynamics.peakRpm
        if (dynamics.displayChanged) fillPathDirty = true
        if (dynamics.peakChanged) {
            updatePeakAlpha()
            peakPathDirty = true
        }
    }

    private fun cancelPeakDecayWake() {
        if (scheduledPeakWakeAtMs != 0L) {
            removeCallbacks(peakDecayWakeRunnable)
            scheduledPeakWakeAtMs = 0L
        }
    }

    private fun schedulePeakDecayWake(wakeAtMs: Long, nowMs: Long) {
        if (wakeAtMs == scheduledPeakWakeAtMs) return
        cancelPeakDecayWake()
        scheduledPeakWakeAtMs = wakeAtMs
        if (wakeAtMs != 0L) postDelayed(peakDecayWakeRunnable, (wakeAtMs - nowMs).coerceAtLeast(0L))
    }

    private fun shouldDrawGlow(): Boolean =
        isNeonGlowEnabled && thermalLevel == ThermalLevel.NORMAL && !lightSurface

    private fun updatePeakAlpha() {
        val alpha = (150 + 85 * (rpmPeak / MAX_RPM)).toInt().coerceIn(150, 235)
        paintPeak.alpha = alpha
        paintPeakGlow1.alpha = alpha / 3
        paintPeakGlow2.alpha = alpha / 2
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    fun setMotionActive(active: Boolean) {
        motionActive = active
        syncMotionVisibility()
    }

    fun setLightSurface(light: Boolean) {
        if (lightSurface == light) return
        lightSurface = light
        val trackColor = if (light) COLOR_LIGHT_TRACK else COLOR_TRACK
        val labelColor = if (light) COLOR_LIGHT_LABEL else COLOR_LABEL
        val subColor = if (light) COLOR_LIGHT_LABEL else COLOR_SUB
        val yellowColor = if (light) COLOR_LIGHT_YELLOW else COLOR_YELLOW
        val yellowZoneColor = if (light) COLOR_LIGHT_YELLOW_ZONE else COLOR_YELLOW_ZONE
        val redColor = if (light) COLOR_LIGHT_RED else COLOR_RED_SOLID
        val redZoneColor = if (light) COLOR_LIGHT_RED_ZONE else COLOR_RED_ZONE
        val peakColor = if (light) COLOR_DARK_BAR else COLOR_WHITE
        paintTrack.color = trackColor
        paintTickMinor.color = trackColor
        paintTickMajorLabel.color = labelColor
        paintTickMajorYellow.color = yellowColor
        paintTickMajorRed.color = redColor
        paintYellowZone.color = yellowZoneColor
        paintRedZone.color = redZoneColor
        paintNumberNormal.color = labelColor
        paintSub.color = subColor
        paintPeak.color = peakColor
        paintPeakGlow1.color = peakColor
        paintPeakGlow2.color = peakColor
        updatePeakAlpha()
        rebuildSurfaceShaders()
        invalidate()
    }

    fun setMinFrameIntervalMs(intervalMs: Long) {
        val clamped = intervalMs.coerceAtLeast(0L)
        if (minFrameIntervalMs == clamped) return
        minFrameIntervalMs = clamped
        applyFrameInterval(glowChanged = false)
    }

    private fun effectiveFrameIntervalMs(): Long? =
        ThermalRenderBudget.intervalMs(thermalLevel)?.let { maxOf(it, minFrameIntervalMs) }

    fun setThermalLevel(level: ThermalLevel) {
        val glowChanged = (thermalLevel == ThermalLevel.NORMAL) != (level == ThermalLevel.NORMAL)
        thermalLevel = level
        applyFrameInterval(glowChanged)
    }

    private fun applyFrameInterval(glowChanged: Boolean) {
        val interval = effectiveFrameIntervalMs()
        if (frameIntervalMs == interval) {
            if (glowChanged && canRender()) frameScheduler.request()
            return
        }
        frameIntervalMs = interval
        if (interval == null) frameScheduler.cancel()
        frameScheduler.updateInterval(interval)
        val requested = syncMotionVisibility()
        if (!requested && (interval == null || glowChanged) && canRender()) frameScheduler.request()
    }

    private fun canRender(): Boolean =
        motionActive && isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun canAnimate(): Boolean =
        canRender() && frameIntervalMs != null && ValueAnimator.areAnimatorsEnabled()

    private fun stopAnimators() {
        removeCallbacks(demoStartRunnable)
        removeCallbacks(demoModeRunnable)
        cancelPeakDecayWake()
        stopDemoMode()
        calibrationAnimator.cancel()
    }

    private fun snapToDynamicsAfterStop(): Boolean {
        val hadSyntheticSweep = demoActive || calibrationAnimator.isRunning
        stopAnimators()
        val snapped = dynamics.snapDisabled()
        if (snapped) applyDynamicsFlags()
        val aligned = hadSyntheticSweep || rpmDisplay != dynamics.displayRpm
        if (aligned) {
            rpmDisplay = dynamics.displayRpm
            fillPathDirty = true
        }
        return snapped || aligned
    }

    private fun resetMotionState() {
        frameScheduler.cancel()
        stopAnimators()
        dynamics.reset()
        applyDynamicsFlags()
    }

    private fun syncMotionVisibility(): Boolean {
        val canDraw = canRender()
        val becameRenderable = canDraw && !renderVisible
        renderVisible = canDraw
        if (!canDraw) frameScheduler.cancel()

        val visible = canAnimate()
        if (!visible) {
            var snapped = false
            if (visible != motionVisible) {
                motionVisible = false
                if (!canDraw) resetMotionState() else snapped = snapToDynamicsAfterStop()
            } else {
                stopAnimators()
            }
            if (becameRenderable || snapped) {
                frameScheduler.request()
                return true
            }
            return false
        }
        if (visible == motionVisible) return false
        motionVisible = true
        resetMotionState()
        frameScheduler.request()
        if (demoAllowed && dynamics.targetRpm == 0f) {
            if (demoRequested) postDelayed(demoModeRunnable, 2_000L)
            else if (allowStartupCalibration && !calibrationStarted) postDelayed(demoStartRunnable, 1_200L)
        }
        return true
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
        renderVisible = false
        motionVisible = false
        resetMotionState()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        buildGeometry(w, h)
        lastFillLen = -1f
        peakPathDirty = true
        fillPathDirty = true
    }

    // ─────────────────────────────────────────────────────────────────────
    // Geometría — ejecutada en onSizeChanged; shaders solo en cambio de tema
    // ─────────────────────────────────────────────────────────────────────

    private fun buildGeometry(w: Int, h: Int) {
        val d = resources.displayMetrics.density.coerceAtLeast(0.5f)
        val scale = minOf(w / (320f * d), h / (200f * d)).coerceIn(0.60f, 1.35f)
        val s = d * scale
        showSubText = h >= 145f * d && w >= 220f * d

        configureMetrics(s)
        val totalLen = buildTrackAndZones(w, h, s)
        if (totalLen <= 0f) return
        buildTicks(w, s, totalLen)
        rebuildSurfaceShaders()

        subTextX = w - 16f * s
        subTextY = h - 12f * s
    }

    private fun configureMetrics(s: Float) {
        glowRadius = (16f * s).coerceAtLeast(1f)
        peakHalfSegmentPx = 3f * s

        val sharpW = 4.8f * s
        val trackW = 4.4f * s
        paintTrack.strokeWidth           = trackW
        paintSharp.strokeWidth           = sharpW
        paintYellowZone.strokeWidth      = trackW
        paintRedZone.strokeWidth         = trackW
        paintPeak.strokeWidth            = 2.2f * s
        paintPeakGlow1.strokeWidth       = paintPeak.strokeWidth * 3f
        paintPeakGlow2.strokeWidth       = paintPeak.strokeWidth * 1.5f
        paintTickMinor.strokeWidth       = 1.8f * s
        paintTickMajorLabel.strokeWidth  = 3.4f * s
        paintTickMajorYellow.strokeWidth = 3.4f * s
        paintTickMajorRed.strokeWidth    = 3.6f * s

        textSizeNormal    = 22f * s
        textSizeHighlight = 26f * s
        paintNumberNormal.textSize    = textSizeNormal
        paintNumberHighlight.textSize = textSizeHighlight
        paintSub.textSize             = (12f * s).coerceAtLeast(10f)
    }

    private fun clearPaths() {
        pathFullTrack.reset()
        pathTrack.reset()
        pathYellowZone.reset()
        pathRedZone.reset()
        pathFill.reset()
        pathPeak.reset()
        measureMain.setPath(pathFullTrack, false)
    }

    private fun buildTrackAndZones(w: Int, h: Int, s: Float): Float {
        val padX = 20f * s
        val topM = 46f * s
        val botM = 18f * s
        val pt1x = padX;      val pt1y = h - botM
        val pt2x = w * 0.35f; val pt2y = topM
        val pt3x = w * 0.75f; val pt3y = topM
        val pt4x = w - padX;  val pt4y = topM + 26f * s

        val len1 = hypot(pt1x - pt2x, pt1y - pt2y)
        val len2 = hypot(pt3x - pt2x, pt3y - pt2y)
        val len3 = hypot(pt4x - pt3x, pt4y - pt3y)
        if (pt4x <= pt1x || len1 <= 1e-3f || len2 <= 1e-3f || len3 <= 1e-3f) {
            clearPaths()
            return 0f
        }

        val r = minOf(12f * s, len1 * 0.45f, len2 * 0.45f, len3 * 0.45f)
        val c1sX = pt2x + (pt1x - pt2x) / len1 * r
        val c1sY = pt2y + (pt1y - pt2y) / len1 * r
        val c1eX = pt2x + (pt3x - pt2x) / len2 * r
        val c1eY = pt2y + (pt3y - pt2y) / len2 * r
        val c2sX = pt3x + (pt2x - pt3x) / len2 * r
        val c2sY = pt3y + (pt2y - pt3y) / len2 * r
        val c2eX = pt3x + (pt4x - pt3x) / len3 * r
        val c2eY = pt3y + (pt4y - pt3y) / len3 * r

        pathFullTrack.reset()
        pathFullTrack.moveTo(pt1x, pt1y)
        pathFullTrack.lineTo(c1sX, c1sY)
        pathFullTrack.quadTo(pt2x, pt2y, c1eX, c1eY)
        pathFullTrack.lineTo(c2sX, c2sY)
        pathFullTrack.quadTo(pt3x, pt3y, c2eX, c2eY)
        pathFullTrack.lineTo(pt4x, pt4y)

        measureMain.setPath(pathFullTrack, false)
        val totalLen = measureMain.length
        if (totalLen <= 0f) {
            clearPaths()
            return 0f
        }

        val yellowStartLen = totalLen * (YELLOW_RPM / MAX_RPM)
        val redStartLen = totalLen * (REDLINE_RPM / MAX_RPM)

        pathTrack.reset()
        measureMain.getSegment(0f, yellowStartLen, pathTrack, true)
        pathYellowZone.reset()
        measureMain.getSegment(yellowStartLen, redStartLen, pathYellowZone, true)
        pathRedZone.reset()
        measureMain.getSegment(redStartLen, totalLen, pathRedZone, true)

        measureMain.getPosTan(yellowStartLen, tmpPos, null)
        val yellowX = tmpPos[0]
        measureMain.getPosTan(redStartLen, tmpPos, null)
        val redX = tmpPos[0]
        val span = (pt4x - pt1x).coerceAtLeast(1f)
        gradStartX = pt1x
        gradEndX = pt4x
        yellowStartStop = ((yellowX - pt1x) / span - 0.08f).coerceIn(0.05f, 0.88f)
        yellowStop = ((yellowX - pt1x) / span).coerceIn(yellowStartStop + 0.01f, 0.93f)
        redStop = ((redX - pt1x) / span).coerceIn(yellowStop + 0.01f, 0.98f)
        return totalLen
    }

    private fun buildTicks(w: Int, s: Float, totalLen: Float) {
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

        val tickMajorLen   = 11f * s
        val tickNumberDist = 22f * s
        val edgePad = (12f * s).coerceAtMost(w * 0.5f)
        val minBaseline = -paintNumberHighlight.fontMetrics.ascent + 2f * s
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

            val baselineOffset = (1f + ny) * textSizeNormal * 0.35f
            majorLabelPos[i][0] = (x1 + nx * tickNumberDist).coerceIn(edgePad, w - edgePad)
            majorLabelPos[i][1] = (y1 + ny * tickNumberDist + baselineOffset).coerceAtLeast(minBaseline)
        }
        majorBaseFloatCount   = baseCount * 4
        majorYellowFloatCount = yellowCount * 4
        majorRedFloatCount    = redCount * 4
    }

    private fun rebuildSurfaceShaders() {
        val baseBarColor = if (lightSurface) COLOR_DARK_BAR else COLOR_WHITE
        val yellowColor = if (lightSurface) COLOR_LIGHT_YELLOW else COLOR_YELLOW
        val redColor = if (lightSurface) COLOR_LIGHT_RED else COLOR_RED_SOLID
        for (i in MAJOR_MARKS.indices) {
            majorColors[i] = barColor(MAJOR_MARKS[i].toFloat())
        }
        if (glowRadius <= 0f || gradEndX <= gradStartX) return

        if (lightSurface || !isNeonGlowEnabled) {
            glowShaderWhite = null
            glowShaderYellow = null
            glowShaderRed = null
            paintGlow.shader = null
        } else {
            glowShaderWhite = RadialGradient(
                0f, 0f, glowRadius,
                intArrayOf(ColorUtils.setAlphaComponent(baseBarColor, 180), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            glowShaderYellow = RadialGradient(
                0f, 0f, glowRadius,
                intArrayOf(ColorUtils.setAlphaComponent(yellowColor, 185), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            glowShaderRed = RadialGradient(
                0f, 0f, glowRadius,
                intArrayOf(ColorUtils.setAlphaComponent(redColor, 205), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
        }
        paintSharp.shader = LinearGradient(
            gradStartX, 0f, gradEndX, 0f,
            intArrayOf(baseBarColor, baseBarColor, yellowColor, redColor),
            floatArrayOf(0f, yellowStartStop, yellowStop, redStop),
            Shader.TileMode.CLAMP
        )
    }

    private fun rebuildPeakPath() {
        val totalLen = measureMain.length
        if (totalLen <= 0f || rpmPeak <= TachoDynamics.PEAK_MIN_RPM) {
            pathPeak.reset()
            peakPathDirty = false
            return
        }
        val peakFrac = (rpmPeak / MAX_RPM).coerceIn(0f, 1f)
        val center = totalLen * peakFrac
        pathPeak.reset()
        measureMain.getSegment(
            (center - peakHalfSegmentPx).coerceAtLeast(0f),
            (center + peakHalfSegmentPx).coerceAtMost(totalLen),
            pathPeak, true,
        )
        peakPathDirty = false
    }

    private fun rebuildFillPath() {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return
        val fillLen = totalLen * (rpmDisplay / MAX_RPM).coerceIn(0f, 1f)
        if (lastFillLen >= 0f && abs(fillLen - lastFillLen) < MIN_FILL_CHANGE_PX &&
            fillLen != 0f && fillLen != totalLen && (fillLen > 1f) == (lastFillLen > 1f)
        ) {
            fillPathDirty = false
            return
        }
        lastFillLen = fillLen
        pathFill.reset()
        if (fillLen > 1f) {
            measureMain.getSegment(0f, fillLen, pathFill, true)
            measureMain.getPosTan(fillLen, posTip, null)
        }
        fillPathDirty = false
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo — sin asignaciones en heap; solo programa callbacks si cambia el deadline
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        val animating = canAnimate()
        if (animating && !calibrationAnimator.isRunning && !demoActive) {
            val nowNs = SystemClock.elapsedRealtimeNanos()
            val nowMs = nowNs / 1_000_000L
            dynamics.stepFrame(nowMs, nowNs)
            applyDynamicsFlags()
            schedulePeakDecayWake(dynamics.peakWakeAtMs, nowMs)
            if (dynamics.needsNextFrame) frameScheduler.request()
        } else if (!animating) {
            if (motionVisible || demoActive || calibrationAnimator.isRunning || scheduledPeakWakeAtMs != 0L) {
                motionVisible = false
                snapToDynamicsAfterStop()
            } else if (dynamics.snapDisabled()) {
                applyDynamicsFlags()
            }
        }

        if (fillPathDirty) rebuildFillPath()
        if (peakPathDirty) rebuildPeakPath()

        canvas.drawPath(pathTrack,      paintTrack)
        canvas.drawPath(pathYellowZone, paintYellowZone)
        canvas.drawPath(pathRedZone,    paintRedZone)

        drawPeak(canvas)
        drawFillAndGlow(canvas)

        canvas.drawLines(minorTickLines, paintTickMinor)
        drawMajorTicks(canvas)

        if (showSubText) {
            canvas.drawText("1/min x 1000", subTextX, subTextY, paintSub)
        }
    }

    private fun drawPeak(canvas: Canvas) {
        if (rpmPeak <= TachoDynamics.PEAK_MIN_RPM) return
        if (shouldDrawGlow()) {
            canvas.drawPath(pathPeak, paintPeakGlow1)
            canvas.drawPath(pathPeak, paintPeakGlow2)
        }
        canvas.drawPath(pathPeak, paintPeak)
    }

    private fun drawFillAndGlow(canvas: Canvas) {
        if (lastFillLen <= 1f) return
        canvas.drawPath(pathFill, paintSharp)
        if (!shouldDrawGlow() || glowShaderWhite == null) return

        val targetShader = when {
            rpmDisplay >= REDLINE_RPM -> glowShaderRed
            rpmDisplay >= YELLOW_RPM  -> glowShaderYellow
            else                      -> glowShaderWhite
        }
        if (paintGlow.shader !== targetShader) paintGlow.shader = targetShader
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

        val labelBase = if (lightSurface) COLOR_LIGHT_LABEL else COLOR_LABEL
        for (i in MAJOR_MARKS.indices) {
            val x = majorLabelPos[i][0]
            val y = majorLabelPos[i][1]
            val dist = abs(MAJOR_MARKS[i].toFloat() - rpmDisplay)
            val highlightFrac = (1f - (dist / 1000f)).coerceIn(0f, 1f)

            if (highlightFrac > 0.1f) {
                paintNumberHighlight.color = ColorUtils.blendARGB(labelBase, majorColors[i], highlightFrac)
                canvas.drawText(majorLabels[i], x, y, paintNumberHighlight)
            } else {
                canvas.drawText(majorLabels[i], x, y, paintNumberNormal)
            }
        }
    }

    private fun barColor(rpm: Float): Int = when {
        rpm >= REDLINE_RPM -> if (lightSurface) COLOR_LIGHT_RED else COLOR_RED_SOLID
        rpm >= YELLOW_RPM  -> if (lightSurface) COLOR_LIGHT_YELLOW else COLOR_YELLOW
        else               -> if (lightSurface) COLOR_DARK_BAR else COLOR_WHITE
    }

    private fun startDemoMode() {
        demoRequested = true
        if (!canAnimate() || !demoAllowed || dynamics.targetRpm != 0f || demoActive) return
        removeCallbacks(demoStartRunnable)
        calibrationAnimator.cancel()
        calibrationStarted = true
        demoActive = true
        demoAnimator = ValueAnimator.ofFloat(0f, 2500f, 1500f, 4800f, 800f).apply {
            duration = 6_000L
            repeatCount = ValueAnimator.INFINITE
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
