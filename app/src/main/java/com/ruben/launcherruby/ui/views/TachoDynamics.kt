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
        private const val VELOCITY_SNAP_THRESHOLD = 40f
        private const val OMEGA_UP = 26f
        private const val OMEGA_DOWN = 9.5f
        private const val MAX_DT_SEC = 0.064f
        const val PEAK_HOLD_MS = 1_100L
        const val PEAK_DECAY_RPM_PER_SEC = 1_150f
        const val PEAK_MIN_RPM = 100f

        private fun clampDtSec(dtNs: Long): Float =
            (dtNs / 1_000_000_000f).coerceIn(0.001f, MAX_DT_SEC)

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
    private var rpmVelocity: Float = 0f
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

    fun setTarget(rpm: Int, nowMs: Long, animate: Boolean, trackPeak: Boolean, minVisualChangeRpm: Float = 0f): Boolean {
        val clamped = rpm.toFloat().coerceIn(0f, maxRpm)
        val previousRealRpm = realRpm
        if (trackPeak) realRpm = clamped
        if (animate && trackPeak && !sweepTarget && abs(clamped - targetRpm) < minVisualChangeRpm &&
            visualZone(clamped) == visualZone(targetRpm)
        ) return false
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
            rpmVelocity = 0f
            peakRpm = if (trackPeak) clamped else minOf(peakRpm, clamped)
            lastFrameTimeNs = 0L
            needsNextFrame = false
            peakWakeAtMs = 0L
        } else if (trackPeak) {
            if (clamped >= peakRpm || (previousRealRpm >= peakRpm && peakRpm > PEAK_MIN_RPM)) {
                peakHoldStartMs = nowMs
            }
            if (clamped >= peakRpm) peakRpm = clamped
        } else if (peakRpm > PEAK_MIN_RPM) {
            peakHoldStartMs = nowMs
        }
        displayChanged = displayRpm != prevDisplay
        peakChanged = peakRpm != prevPeak
        return true
    }

    private fun visualZone(rpm: Float): Int = when {
        rpm == 0f -> 0
        rpm <= PEAK_MIN_RPM -> 1
        rpm < GaugeThresholds.RPM_YELLOW -> 2
        rpm < GaugeThresholds.RPM_REDLINE -> 3
        rpm < maxRpm -> 4
        else -> 5
    }

    fun snapDisabled(): Boolean {
        val prevDisplay = displayRpm
        val prevPeak = peakRpm
        if (!sweepTarget && targetRpm != realRpm) {
            targetRpm = realRpm
            peakRpm = realRpm
        }
        if (displayRpm != targetRpm) displayRpm = targetRpm
        if (peakRpm > targetRpm) peakRpm = targetRpm
        rpmVelocity = 0f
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
        val dtSec = clampDtSec(dtNs)
        val omega = if (targetRpm >= prevDisplay) OMEGA_UP else OMEGA_DOWN
        val offset = prevDisplay - targetRpm
        if (offset * rpmVelocity > 0f) rpmVelocity = 0f
        val decay = exp(-omega * dtSec)
        val temp = (rpmVelocity + omega * offset) * dtSec
        val rawNextVelocity = (rpmVelocity - omega * temp) * decay
        val unclampedDisplay = targetRpm + (offset + temp) * decay
        val rawNextDisplay = unclampedDisplay.coerceIn(minOf(prevDisplay, targetRpm), maxOf(prevDisplay, targetRpm))
        val hitBound = rawNextDisplay != unclampedDisplay
        val boundedVelocity = if (hitBound) 0f else rawNextVelocity
        val settled = abs(targetRpm - rawNextDisplay) <= SNAP_THRESHOLD &&
            abs(boundedVelocity) <= VELOCITY_SNAP_THRESHOLD
        val nextDisplay = if (settled) targetRpm else rawNextDisplay
        rpmVelocity = if (settled) 0f else boundedVelocity
        val displayActive = !settled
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
        rpmVelocity = 0f
    }

    fun reset() {
        targetRpm = realRpm
        sweepTarget = false
        displayRpm = targetRpm
        peakRpm = targetRpm
        rpmVelocity = 0f
        peakHoldStartMs = 0L
        lastFrameTimeNs = 0L
        displayChanged = true
        peakChanged = true
        needsNextFrame = false
        peakWakeAtMs = 0L
    }
}
