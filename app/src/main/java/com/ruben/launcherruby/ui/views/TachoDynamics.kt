package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.ui.home.dashboard.GaugeThresholds
import kotlin.math.abs
import kotlin.math.exp

/**
 * Stateful interpolation & peak-hold dynamics for [AngularTachoView].
 * Mutates internal primitive fields in place so [AngularTachoView.onDraw] allocates zero objects.
 */
internal class TachoDynamics(private val maxRpm: Float = GaugeThresholds.RPM_MAX.toFloat()) {
    companion object {
        const val SNAP_THRESHOLD = 4f
        private const val LERP_TAU_SEC = 0.058f
        private const val MIN_ALPHA = 0.08f
        private const val MAX_DT_SEC = 0.064f
        const val PEAK_HOLD_MS = 1_100L
        const val PEAK_DECAY_RPM_PER_SEC = 1_150f
        const val PEAK_MIN_RPM = 100f

        private fun clampDtSec(dtNs: Long): Float =
            (dtNs / 1_000_000_000f).coerceIn(0.001f, MAX_DT_SEC)

        fun stepDisplayRpm(current: Float, target: Float, dtNs: Long): Float {
            val diff = target - current
            if (abs(diff) <= SNAP_THRESHOLD) return target
            val dtSec = clampDtSec(dtNs)
            val alpha = (1f - exp(-dtSec / LERP_TAU_SEC)).coerceAtLeast(MIN_ALPHA)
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
            val dtSec = clampDtSec(dtNs)
            val next = currentPeak - PEAK_DECAY_RPM_PER_SEC * dtSec
            val clamped = maxOf(displayRpm, next)
            return if (clamped <= PEAK_MIN_RPM) 0f else clamped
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
    var peakWakeAtMs: Long = 0L
        private set

    fun setTarget(rpm: Int, nowMs: Long, animate: Boolean, trackPeak: Boolean): Boolean {
        val clamped = rpm.toFloat().coerceIn(0f, maxRpm)
        if (clamped == targetRpm && sweepTarget == !trackPeak &&
            (animate || (displayRpm == clamped && peakRpm <= clamped))) {
            return false
        }
        val prevDisplay = displayRpm
        val prevPeak = peakRpm
        targetRpm = clamped
        sweepTarget = !trackPeak

        if (!animate) {
            displayRpm = clamped
            peakRpm = if (trackPeak) clamped else minOf(peakRpm, clamped)
            lastFrameTimeNs = 0L
            needsNextFrame = false
            peakWakeAtMs = 0L
        } else if (trackPeak) {
            if (clamped >= peakRpm || (realRpm >= peakRpm && peakRpm > PEAK_MIN_RPM)) {
                peakHoldStartMs = nowMs
            }
            if (clamped >= peakRpm) peakRpm = clamped
        } else if (peakRpm > PEAK_MIN_RPM) {
            peakHoldStartMs = nowMs
        }
        if (trackPeak) realRpm = clamped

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
        peakWakeAtMs = 0L
        return true
    }

    fun stepFrame(nowMs: Long, nowNs: Long) {
        if (lastFrameTimeNs != 0L && nowNs <= lastFrameTimeNs) {
            displayChanged = false
            peakChanged = false
            return
        }
        val dtNs = if (lastFrameTimeNs == 0L) 16_000_000L else nowNs - lastFrameTimeNs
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
        val peakAboveDisplay = nextPeak > nextDisplay && nextPeak > PEAK_MIN_RPM
        val peakDecaying = peakAboveDisplay && holdElapsedMs >= PEAK_HOLD_MS

        displayRpm = nextDisplay
        peakRpm = nextPeak
        displayChanged = nextDisplay != prevDisplay
        peakChanged = nextPeak != prevPeak
        needsNextFrame = displayActive || peakDecaying
        peakWakeAtMs = if (!needsNextFrame && peakAboveDisplay) peakHoldStartMs + PEAK_HOLD_MS else 0L
        if (!needsNextFrame) lastFrameTimeNs = 0L
    }

    fun alignDisplay(rpm: Float) {
        displayRpm = rpm.coerceIn(0f, maxRpm)
    }

    fun reset() {
        targetRpm = realRpm
        sweepTarget = false
        displayRpm = targetRpm
        peakRpm = targetRpm
        peakHoldStartMs = 0L
        lastFrameTimeNs = 0L
        displayChanged = true
        peakChanged = true
        needsNextFrame = false
        peakWakeAtMs = 0L
    }
}
