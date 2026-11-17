package com.ruben.launcherruby.ui.home.music

import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.music.policy.PlaybackPositionEstimator
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomePrefsCache
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

interface HomeVinylPort {
    fun card(): HomeVinylCard?
    fun observeRenderingVisibility(onChanged: (Boolean) -> Unit): HomeVinylWork
    fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork
    fun scheduleHandoff(delayMs: Long, onExpired: () -> Unit): HomeVinylWork
}

interface HomeVinylCard {
    val isRenderingVisible: Boolean
    fun setCircularRadius()
    var rotation: Float
    fun setRectangularRadius()
}

interface HomeVinylWork { fun cancel() }

/** Owns vinyl eligibility, its single frame loop, and the artwork handoff work. */
class HomeVinylController(
    private val port: HomeVinylPort,
    private val vinylEnabled: () -> Boolean,
    private val stateProvider: () -> MusicManager.MusicState?,
    private val timestampProvider: () -> Long,
    private val isHostAvailable: () -> Boolean,
    private val motionAllowed: () -> Boolean = { true },
    private val nowMs: () -> Long = SystemClock::elapsedRealtime
) {
    constructor(
        lifecycleScope: LifecycleCoroutineScope,
        prefsCache: HomePrefsCache,
        cardProvider: () -> AlbumArtCardView?,
        artworkProvider: () -> ImageView?,
        stateProvider: () -> MusicManager.MusicState?,
        timestampProvider: () -> Long,
        isActivityDestroyed: () -> Boolean,
        motionAllowed: () -> Boolean = { true }
    ) : this(
        AndroidHomeVinylPort(lifecycleScope, cardProvider, artworkProvider), { prefsCache.vinylEffect }, stateProvider,
        timestampProvider, { !isActivityDestroyed() }, { prefsCache.motion.ambient && motionAllowed() }
    )

    private var hasArtwork = false
    private var resumed = false
    private var destroyed = false
    private var thermalLevel = ThermalLevel.NORMAL
    private var renderingVisible = false
    private var visibilityWork: HomeVinylWork? = null
    private var spinWork: HomeVinylWork? = null
    private var handoffWork: HomeVinylWork? = null
    private var activeCard: HomeVinylCard? = null
    private var spinGeneration = 0L
    private var activeSpinGeneration: Long? = null
    private var handoffGeneration = 0L
    private var vinylSpeedHoldUntilMs = 0L
    private var vinylEndHoldUntilMs = 0L
    private var vinylCurrentSpeed = NORMAL_SPEED
    private var vinylTargetSpeed = NORMAL_SPEED
    private var vinylLastFrameMs = 0L
    private var lastVinylSpinUpMs: Long? = null

    fun onResume() {
        if (destroyed) return
        resumed = true
        renderingVisible = port.card()?.isRenderingVisible == true
        if (visibilityWork == null) {
            visibilityWork = port.observeRenderingVisibility { visible ->
                if (renderingVisible == visible) return@observeRenderingVisibility
                renderingVisible = visible
                if (resumed && !destroyed) reevaluate()
            }
        }
        reevaluate()
    }

    /** Close eligibility before cancellation so late STARTED callbacks cannot restart it. */
    fun onPause() {
        if (destroyed) return
        resumed = false
        visibilityWork?.cancel()
        visibilityWork = null
        stopMotion(clearHolds = true)
    }

    /** Terminal cleanup; late callbacks must be inert. */
    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        resumed = false
        visibilityWork?.cancel()
        visibilityWork = null
        stopMotion(clearHolds = true)
        activeCard = null
    }

    fun onMusicStateChanged(state: MusicManager.MusicState) {
        if (destroyed) return
        if (state.esRadio) stopMotion(clearHolds = true, resetRotation = true)
        extendHoldAfterPause(state)
        updateEffect(shouldSpin(state))
    }

    fun onNewAlbumArt(hasBitmap: Boolean, isNewTrack: Boolean) {
        if (destroyed) return
        hasArtwork = hasBitmap
        if (!hasBitmap) stopMotion(clearHolds = true, resetRotation = true)
        if (hasBitmap && isNewTrack && allowsAnimation()) maintainArtworkMomentum()
        val state = stateProvider()
        state?.let(::extendHoldAfterPause)
        updateEffect(state?.let(::shouldSpin) == true)
    }

    fun onPreferenceChanged() {
        if (destroyed) return
        if (!vinylEnabled()) {
            stopMotion(clearHolds = true, resetRotation = true)
            port.card()?.setRectangularRadius()
        } else {
            reevaluate()
        }
    }

    fun onMotionPolicyChanged() {
        if (!destroyed) reevaluate()
    }

    fun setThermalLevel(level: ThermalLevel) {
        if (thermalLevel == level) return
        thermalLevel = level
        onMotionPolicyChanged()
    }

    private fun reevaluate() {
        val state = stateProvider()
        updateEffect(state?.let(::shouldSpin) == true)
    }

    private fun updateEffect(shouldSpin: Boolean) {
        if (!vinylEnabled()) {
            stopMotion(clearHolds = true, resetRotation = true)
            port.card()?.setRectangularRadius()
            return
        }
        val card = port.card()
        if (card == null) {
            stopMotion(clearHolds = true)
            return
        }
        card.setCircularRadius()
        if (!allowsAnimation() || !card.isRenderingVisible) {
            stopMotion(clearHolds = true)
            return
        }
        if (shouldSpin) startSpin(card) else stopMotion(clearHolds = false)
    }

    private fun allowsAnimation() = resumed && renderingVisible && !destroyed && isHostAvailable() && motionAllowed() &&
        thermalLevel != ThermalLevel.HOT && vinylEnabled()

    private fun startSpin(card: HomeVinylCard) {
        if (activeSpinGeneration != null) return
        val generation = ++spinGeneration
        activeSpinGeneration = generation
        activeCard = card
        vinylLastFrameMs = nowMs()
        val work = port.startSpin({ spinFrame(generation, card) }, { finishSpin(generation, card) })
        // Main.immediate can finish before startSpin returns.
        if (activeSpinGeneration == generation) spinWork = work else work.cancel()
    }

    private fun spinFrame(generation: Long, card: HomeVinylCard): Long? {
        if (destroyed || activeSpinGeneration != generation) return null
        renderingVisible = renderingVisible && card.isRenderingVisible
        if (!allowsAnimation()) {
            clearHolds()
            cancelHandoff()
            return null
        }
        val state = stateProvider() ?: return null
        extendHoldAfterPause(state)
        if (!shouldSpin(state)) return null
        updateSpeed(state)
        val now = nowMs()
        val delta = (now - vinylLastFrameMs).coerceIn(0L, FRAME_DELTA_MAX_MS)
        vinylLastFrameMs = now
        if (abs(vinylTargetSpeed - vinylCurrentSpeed) > 0.001f) {
            val smoothing = 1f - (1f - SMOOTHING_60_FPS).pow(delta / BASE_FRAME_MS)
            vinylCurrentSpeed += (vinylTargetSpeed - vinylCurrentSpeed) * smoothing
        } else {
            vinylCurrentSpeed = vinylTargetSpeed
        }
        card.rotation = (card.rotation + DEGREES_PER_MS * vinylCurrentSpeed * delta) % 360f
        return ThermalRenderBudget.intervalMs(thermalLevel)?.coerceAtLeast(MIN_FRAME_INTERVAL_MS)
    }

    private fun finishSpin(generation: Long, card: HomeVinylCard) {
        if (activeSpinGeneration != generation) return
        activeSpinGeneration = null
        spinWork = null
        if (activeCard === card) activeCard = null
    }

    private fun stopMotion(clearHolds: Boolean, resetRotation: Boolean = false) {
        cancelHandoff()
        val card = activeCard ?: port.card()
        activeSpinGeneration = null
        val work = spinWork
        spinWork = null
        work?.cancel()
        activeCard = null
        if (clearHolds) clearHolds()
        if (resetRotation) {
            vinylTargetSpeed = NORMAL_SPEED
            vinylCurrentSpeed = NORMAL_SPEED
            card?.rotation = 0f
        }
    }

    private fun cancelHandoff() {
        handoffGeneration++
        handoffWork?.cancel()
        handoffWork = null
    }

    private fun clearHolds() {
        vinylSpeedHoldUntilMs = 0L
        vinylEndHoldUntilMs = 0L
        lastVinylSpinUpMs = null
    }

    private fun shouldSpin(state: MusicManager.MusicState): Boolean {
        val now = nowMs()
        return hasArtwork && !state.esRadio && (state.reproduciendo || now < vinylEndHoldUntilMs || now < vinylSpeedHoldUntilMs)
    }

    private fun extendHoldAfterPause(state: MusicManager.MusicState) {
        if (state.reproduciendo) return
        val lastSpinUp = lastVinylSpinUpMs ?: return
        // Paused frames must not renew the tail on every tick.
        val until = lastSpinUp + END_HOLD_MS
        if (nowMs() >= until) return
        vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, until)
        vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, until)
        setTargetSpeed(vinylTargetSpeed.coerceAtLeast(HANDOFF_SPEED))
    }

    private fun updateSpeed(state: MusicManager.MusicState) {
        val now = nowMs()
        val position = PlaybackPositionEstimator.estimate(state.posicion, state.duracion, state.playbackStatus,
            state.playbackSpeed, state.positionUpdatedAtMs, timestampProvider(), now)
        if (!state.reproduciendo || state.duracion <= 0L) {
            if (now >= vinylSpeedHoldUntilMs && now >= vinylEndHoldUntilMs) setTargetSpeed(NORMAL_SPEED)
            return
        }
        val remaining = (state.duracion - position).coerceAtLeast(0L)
        val target = if (remaining <= SPIN_UP_WINDOW_MS) {
            lastVinylSpinUpMs = now
            if (remaining <= END_HOLD_ARM_MS) {
                val until = now + END_HOLD_MS
                vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, until)
                vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, until)
            }
            val progress = 1.0 - remaining.toDouble() / SPIN_UP_WINDOW_MS
            NORMAL_SPEED + ((MAX_SPEED - NORMAL_SPEED) * exponentialCurve(progress)).toFloat()
        } else if (now < vinylSpeedHoldUntilMs) return else NORMAL_SPEED
        setTargetSpeed(target)
    }

    private fun maintainArtworkMomentum() {
        val lastSpinUp = lastVinylSpinUpMs ?: return
        val now = nowMs()
        val active = activeSpinGeneration != null || now < vinylEndHoldUntilMs
        if (!active || now - lastSpinUp > HANDOFF_RECENT_MS) return
        vinylSpeedHoldUntilMs = now + HANDOFF_HOLD_MS
        setTargetSpeed(vinylTargetSpeed.coerceAtLeast(HANDOFF_SPEED))
        cancelHandoff()
        val generation = ++handoffGeneration
        val work = port.scheduleHandoff(HANDOFF_HOLD_MS) {
            if (generation != handoffGeneration) return@scheduleHandoff
            handoffGeneration++
            handoffWork = null
            if (destroyed || !allowsAnimation()) return@scheduleHandoff
            vinylSpeedHoldUntilMs = 0L
            setTargetSpeed(NORMAL_SPEED)
        }
        if (!destroyed && generation == handoffGeneration) handoffWork = work else work.cancel()
    }

    private fun exponentialCurve(progress: Double): Double {
        val t = progress.coerceIn(0.0, 1.0)
        return (1.0 - exp(-EXPONENTIAL_STRENGTH * t)) * EXP_FACTOR
    }

    private fun setTargetSpeed(speed: Float) { vinylTargetSpeed = speed.coerceIn(NORMAL_SPEED, MAX_SPEED) }

    private companion object {
        const val DEGREES_PER_MS = 360f / 18_000f
        const val NORMAL_SPEED = 1f
        const val MAX_SPEED = 3.5f
        const val HANDOFF_SPEED = 2.75f
        const val SMOOTHING_60_FPS = 0.18f
        const val BASE_FRAME_MS = 16.6667f
        const val EXPONENTIAL_STRENGTH = 2.4
        private val EXP_FACTOR = 1.0 / (1.0 - exp(-EXPONENTIAL_STRENGTH))
        const val SPIN_UP_WINDOW_MS = 10_000L
        const val HANDOFF_HOLD_MS = 3_000L
        const val HANDOFF_RECENT_MS = 7_000L
        const val END_HOLD_ARM_MS = 1_500L
        const val END_HOLD_MS = 6_000L
        const val MIN_FRAME_INTERVAL_MS = 50L
        const val FRAME_DELTA_MAX_MS = 2 * MIN_FRAME_INTERVAL_MS
    }
}

internal class AndroidHomeVinylPort(
    private val scope: LifecycleCoroutineScope,
    private val cardProvider: () -> AlbumArtCardView?,
    private val artworkProvider: () -> ImageView?
) : HomeVinylPort {
    private var cachedCard: AndroidHomeVinylCard? = null

    override fun card(): HomeVinylCard? {
        val card = cardProvider() ?: return null
        val artwork = artworkProvider() ?: return null
        return cachedCard?.takeIf { it.card === card && it.artwork === artwork }
            ?: AndroidHomeVinylCard(card, artwork).also { cachedCard = it }
    }

    override fun observeRenderingVisibility(onChanged: (Boolean) -> Unit): HomeVinylWork {
        val card = cardProvider() ?: return object : HomeVinylWork { override fun cancel() = Unit }
        return VinylVisibilityWork(card, onChanged)
    }
    override fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork =
        JobHomeVinylWork(scope.launch(DispatcherProvider.mainImmediate) {
            try {
                while (isActive) delay(onFrame() ?: break)
            } finally { onFinished() }
        })
    override fun scheduleHandoff(delayMs: Long, onExpired: () -> Unit): HomeVinylWork =
        JobHomeVinylWork(scope.launch(DispatcherProvider.mainImmediate) { delay(delayMs); onExpired() })
}

private class AndroidHomeVinylCard(
    val card: AlbumArtCardView,
    val artwork: ImageView
) : HomeVinylCard {
    override val isRenderingVisible: Boolean
        get() = card.isAttachedToWindow && card.windowVisibility == View.VISIBLE && card.isShown
    override fun setCircularRadius() { card.setVinylShape(true) }
    override var rotation: Float
        get() = artwork.rotation
        set(value) {
            artwork.rotation = value
        }
    override fun setRectangularRadius() { card.setVinylShape(false) }
}

private class JobHomeVinylWork(private val job: Job) : HomeVinylWork { override fun cancel() = job.cancel() }

private class VinylVisibilityWork(
    private val card: AlbumArtCardView,
    onChanged: (Boolean) -> Unit
) : HomeVinylWork {
    private var canceled = false
    private val listener = onChanged

    init { card.onRenderingVisibilityChanged = listener }

    override fun cancel() {
        if (canceled) return
        canceled = true
        if (card.onRenderingVisibilityChanged === listener) {
            card.onRenderingVisibilityChanged = null
        }
    }
}
