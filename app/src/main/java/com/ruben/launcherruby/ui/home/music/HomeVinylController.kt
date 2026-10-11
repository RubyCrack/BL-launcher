package com.ruben.launcherruby.ui.home.music

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomePrefsCache
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.pow

interface HomeVinylPort {
    fun card(): HomeVinylCard?
    fun observeRenderingVisibility(onChanged: (Boolean) -> Unit): HomeVinylWork
    fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork
    fun scheduleHandoff(delayMs: Long, onExpired: () -> Unit): HomeVinylWork
}

interface HomeVinylCard {
    val height: Int
    val isRenderingVisible: Boolean
    var radius: Float
    var rotation: Float
    fun setHardwareLayer(enabled: Boolean)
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
        cardProvider: () -> MaterialCardView?,
        stateProvider: () -> MusicManager.MusicState?,
        timestampProvider: () -> Long,
        isActivityDestroyed: () -> Boolean,
        motionAllowed: () -> Boolean = { true }
    ) : this(
        AndroidHomeVinylPort(lifecycleScope, cardProvider), { prefsCache.vinylEffect }, stateProvider,
        timestampProvider, { !isActivityDestroyed() }, motionAllowed
    )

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
    private var lastVinylSpinUpMs = 0L

    fun onResume() {
        if (destroyed) return
        resumed = true
        renderingVisible = port.card()?.isRenderingVisible == true
        if (visibilityWork == null) {
            visibilityWork = port.observeRenderingVisibility { visible ->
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
        extendHoldAfterPause(state)
        updateEffect(shouldSpin(state))
    }

    fun onNewAlbumArt(hasBitmap: Boolean) {
        if (destroyed) return
        if (hasBitmap && allowsAnimation()) maintainArtworkMomentum()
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
        if (!allowsAnimation()) {
            stopMotion(clearHolds = true)
            return
        }
        val card = port.card()
        if (card == null || !card.isRenderingVisible) {
            stopMotion(clearHolds = true)
            return
        }
        val radius = card.height.toFloat() / 2f
        if (radius > 0) card.radius = radius
        if (shouldSpin) startSpin(card) else stopMotion(clearHolds = false)
    }

    private fun allowsAnimation() = resumed && renderingVisible && !destroyed && isHostAvailable() && motionAllowed() &&
        thermalLevel != ThermalLevel.HOT && vinylEnabled()

    private fun startSpin(card: HomeVinylCard) {
        if (activeSpinGeneration != null) return
        val generation = ++spinGeneration
        activeSpinGeneration = generation
        activeCard = card
        card.setHardwareLayer(true)
        vinylLastFrameMs = nowMs()
        val work = port.startSpin({ spinFrame(generation, card) }, { finishSpin(generation, card) })
        // Main.immediate can finish before startSpin returns.
        if (activeSpinGeneration == generation) spinWork = work else work.cancel()
    }

    private fun spinFrame(generation: Long, card: HomeVinylCard): Long? {
        if (destroyed || activeSpinGeneration != generation) return null
        if (!allowsAnimation() || !card.isRenderingVisible) {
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
        val smoothing = 1f - (1f - SMOOTHING_60_FPS).pow(delta / BASE_FRAME_MS)
        vinylCurrentSpeed += (vinylTargetSpeed - vinylCurrentSpeed) * smoothing
        card.rotation = (card.rotation + DEGREES_PER_MS * vinylCurrentSpeed * delta) % 360f
        return ThermalRenderBudget.intervalMs(thermalLevel)
    }

    private fun finishSpin(generation: Long, card: HomeVinylCard) {
        if (activeSpinGeneration != generation) return
        activeSpinGeneration = null
        spinWork = null
        card.setHardwareLayer(false)
        if (activeCard === card) activeCard = null
    }

    private fun stopMotion(clearHolds: Boolean, resetRotation: Boolean = false) {
        cancelHandoff()
        val card = activeCard ?: port.card()
        activeSpinGeneration = null
        val work = spinWork
        spinWork = null
        work?.cancel()
        card?.setHardwareLayer(false)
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
    }

    private fun shouldSpin(state: MusicManager.MusicState): Boolean {
        val now = nowMs()
        return state.reproduciendo || now < vinylEndHoldUntilMs || now < vinylSpeedHoldUntilMs
    }

    private fun extendHoldAfterPause(state: MusicManager.MusicState) {
        if (state.reproduciendo) return
        val now = nowMs()
        if (now - lastVinylSpinUpMs > END_RECENT_SPIN_MS) return
        val until = now + END_HOLD_MS
        vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, until)
        vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, until)
        setTargetSpeed(vinylTargetSpeed.coerceAtLeast(HANDOFF_SPEED))
    }

    private fun updateSpeed(state: MusicManager.MusicState) {
        val now = nowMs()
        val position = if (state.duracion <= 0L) 0L else
            (state.posicion + now - timestampProvider()).coerceIn(0L, state.duracion)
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
        val now = nowMs()
        val active = activeSpinGeneration != null || now < vinylEndHoldUntilMs
        if (!active || now - lastVinylSpinUpMs > HANDOFF_RECENT_MS) return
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
        const val END_RECENT_SPIN_MS = 7_000L
        const val FRAME_DELTA_MAX_MS = 50L
    }
}

internal class AndroidHomeVinylPort(
    private val scope: LifecycleCoroutineScope,
    private val cardProvider: () -> MaterialCardView?
) : HomeVinylPort {
    private var cachedCard: AndroidHomeVinylCard? = null
    private var lastCardView: MaterialCardView? = null

    override fun card(): HomeVinylCard? {
        val view = cardProvider() ?: return null
        if (view !== lastCardView || cachedCard == null) {
            lastCardView = view
            cachedCard = AndroidHomeVinylCard(view)
        }
        return cachedCard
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

private class AndroidHomeVinylCard(private val card: MaterialCardView) : HomeVinylCard {
    override val isRenderingVisible: Boolean
        get() = card.isAttachedToWindow && card.windowVisibility == View.VISIBLE && card.isShown
    override val height: Int
        get() = card.height
    override var radius: Float
        get() = card.radius
        set(value) { card.radius = value }
    override var rotation: Float
        get() = card.rotation
        set(value) { card.rotation = value }
    override fun setHardwareLayer(enabled: Boolean) {
        card.setLayerType(if (enabled) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE, null)
    }
    override fun setRectangularRadius() { card.radius = 24f * card.resources.displayMetrics.density }
}

private class JobHomeVinylWork(private val job: Job) : HomeVinylWork { override fun cancel() = job.cancel() }

/** Observe ancestor visibility without keeping a polling animation alive while hidden. */
private class VinylVisibilityWork(
    private val card: View,
    private val onChanged: (Boolean) -> Unit
) : HomeVinylWork, View.OnAttachStateChangeListener,
    ViewTreeObserver.OnGlobalLayoutListener {
    private var canceled = false
    private var observer: ViewTreeObserver? = null
    private var lastVisible = renderingVisible()

    init {
        card.addOnAttachStateChangeListener(this)
        attachObserver()
    }

    private fun renderingVisible() =
        card.isAttachedToWindow && card.windowVisibility == View.VISIBLE && card.isShown

    private fun attachObserver() {
        if (!card.isAttachedToWindow) return
        val current = card.viewTreeObserver
        if (observer === current) return
        detachObserver()
        observer = current
        current.addOnGlobalLayoutListener(this)
    }

    private fun detachObserver() {
        observer?.takeIf { it.isAlive }?.let {
            it.removeOnGlobalLayoutListener(this)
        }
        observer = null
    }

    private fun updateVisibility(visible: Boolean = renderingVisible()) {
        if (canceled) return
        if (visible == lastVisible) return
        lastVisible = visible
        onChanged(visible)
    }

    override fun onGlobalLayout() = updateVisibility()
    override fun onViewAttachedToWindow(view: View) { attachObserver(); updateVisibility() }
    override fun onViewDetachedFromWindow(view: View) { detachObserver(); updateVisibility(false) }

    override fun cancel() {
        if (canceled) return
        canceled = true
        card.removeOnAttachStateChangeListener(this)
        detachObserver()
    }
}
