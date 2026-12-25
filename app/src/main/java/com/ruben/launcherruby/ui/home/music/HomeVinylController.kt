package com.ruben.launcherruby.ui.home.music

import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.common.MusicFrameCadence
import com.ruben.launcherruby.ui.home.HomePrefsCache

interface HomeVinylPort {
    fun card(): HomeVinylCard?
    fun observeRenderingVisibility(onChanged: (Boolean) -> Unit): HomeVinylWork
    fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork
    fun clear() = Unit
}

interface HomeVinylCard {
    val isRenderingVisible: Boolean
    fun setCircularRadius()
    var rotation: Float
    fun setRectangularRadius()
}

interface HomeVinylWork { fun cancel() }

/** Owns vinyl eligibility and its single frame loop. */
class HomeVinylController(
    private val port: HomeVinylPort,
    private val vinylEnabled: () -> Boolean,
    private val stateProvider: () -> MusicManager.MusicState?,
    private val isHostAvailable: () -> Boolean,
    private val motionAllowed: () -> Boolean = { true },
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val onSpinningChanged: (() -> Unit)? = null,
    private val onSpinFrame: (() -> Unit)? = null
) {
    constructor(
        prefsCache: HomePrefsCache,
        cardProvider: () -> AlbumArtCardView?,
        artworkProvider: () -> ImageView?,
        stateProvider: () -> MusicManager.MusicState?,
        isActivityDestroyed: () -> Boolean,
        motionAllowed: () -> Boolean = { true },
        onSpinningChanged: (() -> Unit)? = null,
        onSpinFrame: (() -> Unit)? = null
    ) : this(
        AndroidHomeVinylPort(cardProvider, artworkProvider), { prefsCache.vinylEffect }, stateProvider,
        { !isActivityDestroyed() }, { prefsCache.motion.ambient && motionAllowed() },
        onSpinningChanged = onSpinningChanged,
        onSpinFrame = onSpinFrame
    )

    private var hasArtwork = false
    private var resumed = false
    private var destroyed = false
    private var thermalLevel = ThermalLevel.NORMAL
    private var renderingVisible = false
    private var visibilityWork: HomeVinylWork? = null
    private var spinWork: HomeVinylWork? = null
    private var activeCard: HomeVinylCard? = null
    private var spinGeneration = 0L
    private var activeSpinGeneration: Long? = null
    private var pulseStartMs: Long? = null
    private var pulseInitialSpeed = NORMAL_SPEED
    private var vinylLastFrameMs = 0L

    internal val isSpinning: Boolean
        get() = activeSpinGeneration != null

    internal val artworkTransitionDurationMs: Long
        get() = if (canPulse()) 600L else 350L

    private fun canPulse(): Boolean = stateProvider()?.let(::shouldSpin) == true &&
        allowsAnimation() && port.card()?.isRenderingVisible == true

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
        stopMotion()
    }

    /** Terminal cleanup; late callbacks must be inert. */
    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        resumed = false
        visibilityWork?.cancel()
        visibilityWork = null
        stopMotion()
        activeCard = null
        port.clear()
    }

    fun onMusicStateChanged(state: MusicManager.MusicState) {
        if (destroyed) return
        if (state.esRadio) stopMotion(resetRotation = true)
        updateEffect(shouldSpin(state))
    }

    fun onNewAlbumArt(hasBitmap: Boolean, isNewTrack: Boolean) {
        if (destroyed) return
        val canStartPulse = hasBitmap && isNewTrack && canPulse()
        hasArtwork = hasBitmap
        if (!hasBitmap) stopMotion(resetRotation = true)
        if (canStartPulse) {
            val now = nowMs()
            pulseInitialSpeed = speedAt(now)
            pulseStartMs = now
        }
        updateEffect(stateProvider()?.let(::shouldSpin) == true)
    }

    fun onPreferenceChanged() {
        if (!destroyed) reevaluate()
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
            stopMotion(resetRotation = true)
            port.card()?.setRectangularRadius()
            return
        }
        val card = port.card()
        if (card == null) {
            stopMotion()
            return
        }
        card.setCircularRadius()
        if (!allowsAnimation() || !card.isRenderingVisible) {
            stopMotion()
            return
        }
        if (shouldSpin) startSpin(card) else stopMotion()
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
        // Synchronous completion or re-entrant stop can clear activeSpinGeneration before startSpin returns.
        if (activeSpinGeneration == generation) {
            spinWork = work
            onSpinningChanged?.invoke()
        } else {
            work.cancel()
        }
    }

    private fun spinFrame(generation: Long, card: HomeVinylCard): Long? {
        if (destroyed || activeSpinGeneration != generation) return null
        renderingVisible = renderingVisible && card.isRenderingVisible
        if (!allowsAnimation()) {
            clearPulse()
            return null
        }
        val state = stateProvider()
        if (state == null || !shouldSpin(state)) {
            clearPulse()
            return null
        }
        val now = nowMs()
        val delta = (now - vinylLastFrameMs).coerceIn(0L, FRAME_DELTA_MAX_MS)
        vinylLastFrameMs = now
        if (delta > 0L) {
            card.rotation = (card.rotation + DEGREES_PER_MS * speedAt(now) * delta) % 360f
            onSpinFrame?.invoke()
        }
        return ThermalRenderBudget.intervalMs(thermalLevel, MusicFrameCadence.FOREGROUND_INTERVAL_MS)
    }

    private fun finishSpin(generation: Long, card: HomeVinylCard) {
        if (activeSpinGeneration != generation) return
        val wasStarted = spinWork != null
        activeSpinGeneration = null
        spinWork = null
        if (activeCard === card) activeCard = null
        if (wasStarted) onSpinningChanged?.invoke()
    }

    private fun stopMotion(resetRotation: Boolean = false) {
        val wasSpinning = activeSpinGeneration != null
        val card = activeCard ?: port.card()
        activeSpinGeneration = null
        val work = spinWork
        spinWork = null
        work?.cancel()
        activeCard = null
        clearPulse()
        if (resetRotation) card?.rotation = 0f
        if (wasSpinning) onSpinningChanged?.invoke()
    }

    private fun clearPulse() {
        pulseStartMs = null
        pulseInitialSpeed = NORMAL_SPEED
    }

    private fun shouldSpin(state: MusicManager.MusicState): Boolean =
        hasArtwork && !state.esRadio && state.reproduciendo

    private fun speedAt(now: Long): Float {
        val start = pulseStartMs ?: return NORMAL_SPEED
        val elapsed = (now - start).coerceAtLeast(0L)
        if (elapsed >= PULSE_RISE_MS + PULSE_RETURN_MS) {
            clearPulse()
            return NORMAL_SPEED
        }
        val rising = elapsed < PULSE_RISE_MS
        val progress = if (rising) elapsed.toFloat() / PULSE_RISE_MS else
            (elapsed - PULSE_RISE_MS).toFloat() / PULSE_RETURN_MS
        val smooth = progress * progress * (3f - 2f * progress)
        return if (rising) pulseInitialSpeed + (PEAK_SPEED - pulseInitialSpeed) * smooth else
            PEAK_SPEED + (NORMAL_SPEED - PEAK_SPEED) * smooth
    }

    private companion object {
        const val DEGREES_PER_MS = 360f / 18_000f
        const val NORMAL_SPEED = 1f
        const val PEAK_SPEED = 2f
        const val PULSE_RISE_MS = 300L
        const val PULSE_RETURN_MS = 700L
        const val FRAME_DELTA_MAX_MS = 2 * MusicFrameCadence.FOREGROUND_INTERVAL_MS
    }
}

internal class AndroidHomeVinylPort(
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
    override fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork {
        val card = cardProvider()?.takeIf { it.isAttachedToWindow } ?: run {
            onFinished()
            return object : HomeVinylWork { override fun cancel() = Unit }
        }
        var active = true
        lateinit var tick: Runnable
        tick = Runnable {
            if (!active) return@Runnable
            val interval = onFrame()
            if (!active) return@Runnable
            if (interval == null || !card.isAttachedToWindow) {
                active = false
                onFinished()
            } else {
                card.postOnAnimationDelayed(tick, MusicFrameCadence.delayMs(interval))
            }
        }
        card.postOnAnimationDelayed(tick, MusicFrameCadence.delayMs(MusicFrameCadence.FOREGROUND_INTERVAL_MS))
        return object : HomeVinylWork {
            override fun cancel() {
                if (!active) return
                active = false
                card.removeCallbacks(tick)
                onFinished()
            }
        }
    }

    override fun clear() {
        cachedCard = null
    }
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
