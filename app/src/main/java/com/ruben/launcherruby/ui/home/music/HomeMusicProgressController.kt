package com.ruben.launcherruby.ui.home.music

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PendingSeekTracker
import com.ruben.launcherruby.features.music.policy.PlaybackPositionEstimator
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.MusicPlaybackIdentity
import com.ruben.launcherruby.features.music.policy.playbackIdentity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.PillProgressView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Barra de progreso de música + scrubbing (seek), extraído de HomeActivity.
 *
 * Posee su propio estado (el job de avance por segundo y el flag de arrastre del
 * usuario). Las lambdas `currentState` y `lastTimestamp` leen el snapshot monotónico
 * de `HomeMusicStateCoordinator`. Tras un seek, la UI conserva el objetivo hasta que
 * la MediaSession lo confirma o vence un timeout corto.
 *
 * Threading: Main-only (UI + coroutine en mainImmediate).
 *
 * @param progressStyle   estilo de barra configurado (line/block/...).
 * @param currentState    lambda que lee el último MusicState del coordinador.
 * @param lastTimestamp   lambda que lee el instante monotónico del coordinador para extrapolar la posición.
 * @param isActivityGone  true si la Activity está destruida/terminando (corta la coroutine).
 */
class HomeMusicProgressController(
    private val views: HomeViews,
    private val scope: LifecycleCoroutineScope,
    private val musicManager: MusicManager,
    private val progressStyle: () -> String,
    private val currentState: () -> MusicManager.MusicState?,
    private val lastTimestamp: () -> Long,
    private val isActivityGone: () -> Boolean
) {
    private var progressJob: Job? = null
    private var progressSeekingByUser = false
    private var playbackIdentity: MusicPlaybackIdentity? = null
    private var gestureIdentity: MusicPlaybackIdentity? = null
    private var gestureView: View? = null
    private val pendingSeek = PendingSeekTracker(SEEK_CONFIRM_TIMEOUT_MS, SEEK_CONFIRM_TOLERANCE_MS)

    fun actualizarProgreso(state: MusicManager.MusicState) {
        actualizarSeekProgreso(state)
        actualizarBarrasProgreso(state)
        if (shouldAdvance(state) && !isActivityGone()) {
            iniciarProgresoCoroutine()
        } else {
            progressJob?.cancel()
            progressJob = null
        }
    }

    private fun shouldAdvance(state: MusicManager.MusicState): Boolean =
        state.playbackStatus == PlaybackStatus.PLAYING && !state.esRadio && state.duracion > 0L

    private fun iniciarProgresoCoroutine() {
        if (progressJob?.isActive == true) return
        progressJob = scope.launch(DispatcherProvider.mainImmediate) {
            while (isActive) {
                delay(1000L)
                if (isActivityGone()) break
                val latestState = currentState() ?: break
                if (!shouldAdvance(latestState)) break
                actualizarBarrasProgreso(latestState)
            }
        }
    }

    private fun actualizarBarrasProgreso(s: MusicManager.MusicState) {
        synchronizePlaybackIdentity(s)
        if (progressSeekingByUser) return
        if (s.esRadio || s.duracion <= 0L) {
            clearTimeline()
            return
        }
        // coerceAtMost(s.duracion) garantiza actual ≤ duracion; no se necesita if adicional.
        val nowMs = SystemClock.elapsedRealtime()
        val estimated = PlaybackPositionEstimator.estimate(
            positionMs = s.posicion,
            durationMs = s.duracion,
            status = s.playbackStatus,
            playbackSpeed = s.playbackSpeed,
            positionUpdatedAtMs = s.positionUpdatedAtMs,
            fallbackUpdatedAtMs = lastTimestamp(),
            nowMs = nowMs
        )
        val actual = (pendingSeek.displayOverride(s.posicion, nowMs) ?: estimated).coerceIn(0L, s.duracion)
        renderProgressSurface(s.duracion.toInt(), actual.toInt())
        setTimelineText(views.txtTimeCurrent, formatearTiempo(actual))
        setTimelineText(views.txtTimeTotal, formatearTiempo(s.duracion))
    }

    private fun clearTimeline() {
        pendingSeek.reset()
        views.musicProgress?.progress = 0
        views.musicProgressBlock?.progress = 0
        views.musicProgressRing?.progress = 0
        setTimelineText(views.txtTimeCurrent, "")
        setTimelineText(views.txtTimeTotal, "")
    }

    fun actualizarSeekProgreso(state: MusicManager.MusicState) {
        synchronizePlaybackIdentity(state)
        val soportado = isSeekProgresoActivo(state)
        views.musicProgressTouch?.visibility = if (soportado) View.VISIBLE else View.GONE
        views.musicProgressTouch?.isEnabled = soportado
        views.musicProgressTouch?.isClickable = soportado
        views.musicProgressRing?.isEnabled = soportado
        views.musicProgressRing?.isClickable = soportado
        if (!soportado) {
            cancelGesture()
            pendingSeek.reset()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun configurarSeekProgreso() {
        configureSeekTarget(views.musicProgressTouch)
        configureSeekTarget(views.musicProgressRing)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun configureSeekTarget(seekTarget: View?) {
        seekTarget?.let { target ->
            configureSeekAccessibility(target)
            target.setOnTouchListener { view, event ->
                if (
                    view is PillProgressView &&
                    !view.isTrackHit(event.x, event.y)
                ) {
                    false
                } else {
                    manejarTouchSeekProgreso(view, event)
                }
            }
        }
    }

    private fun configureSeekAccessibility(view: View) {
        view.isClickable = true
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfoCompat
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = SeekBar::class.java.name
                val state = currentState()
                val duration = state?.duracion ?: 0L
                if (duration <= 0L) return

                val position = state?.posicion?.coerceIn(0L, duration) ?: 0L
                info.rangeInfo = AccessibilityNodeInfoCompat.RangeInfoCompat.obtain(
                    AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_INT,
                    0f,
                    duration.toFloat(),
                    position.toFloat()
                )
                info.isScrollable = true
                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_FORWARD)
                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_BACKWARD)
            }

            override fun performAccessibilityAction(
                host: View,
                action: Int,
                args: Bundle?
            ): Boolean {
                if (super.performAccessibilityAction(host, action, args)) return true
                val state = currentState() ?: return false
                if (!isSeekProgresoActivo(state)) return false
                val step = maxOf(state.duracion / ACCESSIBILITY_SEEK_STEPS, ACCESSIBILITY_MIN_STEP_MS)
                val targetMs = when (action) {
                    AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD ->
                        state.posicion + step
                    AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD ->
                        state.posicion - step
                    else -> return false
                }.coerceIn(0L, state.duracion)

                synchronizePlaybackIdentity(state)
                if (!musicManager.seekTo(targetMs, state)) return false
                pendingSeek.start(targetMs, SystemClock.elapsedRealtime())
                mostrarPreviewSeek(targetMs, state.duracion)
                host.performClick()
                return true
            }
        })
    }

    private fun manejarTouchSeekProgreso(view: View, event: MotionEvent): Boolean {
        val state = currentState()
        if (state == null || !isSeekProgresoActivo(state)) {
            cancelGesture()
            pendingSeek.reset()
            return false
        }
        synchronizePlaybackIdentity(state)
        if (event.actionMasked != MotionEvent.ACTION_DOWN &&
            (!progressSeekingByUser || gestureView !== view || gestureIdentity != playbackIdentity)) return false
        val targetMs = calcularSeekDesdeTouch(event.x, view.width, state.duracion)

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelGesture()
                progressSeekingByUser = true
                gestureIdentity = playbackIdentity
                gestureView = view
                view.parent?.requestDisallowInterceptTouchEvent(true)
                mostrarPreviewSeek(targetMs, state.duracion)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                mostrarPreviewSeek(targetMs, state.duracion)
                true
            }
            MotionEvent.ACTION_UP -> {
                mostrarPreviewSeek(targetMs, state.duracion)
                cancelGesture()
                view.performClick()
                if (musicManager.seekTo(targetMs, state)) {
                    val now = SystemClock.elapsedRealtime()
                    pendingSeek.start(targetMs, now)
                    mostrarPreviewSeek(targetMs, state.duracion)
                } else actualizarBarrasProgreso(currentState() ?: state)
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelGesture()
                actualizarBarrasProgreso(state)
                true
            }
            else -> false
        }
    }

    private fun isSeekProgresoActivo(state: MusicManager.MusicState): Boolean {
        return HomeMusicPresentationPolicy.canSeek(
            isRadio = state.esRadio,
            supportsSeek = state.soportaSeek,
            durationMs = state.duracion,
            style = progressStyle()
        )
    }

    private fun calcularSeekDesdeTouch(x: Float, width: Int, duracion: Long): Long {
        if (width <= 0 || duracion <= 0L) return 0L
        val fraction = (x / width.toFloat()).coerceIn(0f, 1f)
        return (duracion * fraction).toLong().coerceIn(0L, duracion)
    }

    private fun mostrarPreviewSeek(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        renderProgressSurface(durationMs.toInt(), positionMs.coerceIn(0L, durationMs).toInt())
        setTimelineText(views.txtTimeCurrent, formatearTiempo(positionMs))
        setTimelineText(views.txtTimeTotal, formatearTiempo(durationMs))
    }

    private fun renderProgressSurface(max: Int, progress: Int) {
        // Hidden surfaces keep their old values until selected; initialize the selected
        // view from its own state so switching styles cannot reuse a stale duration.
        when (progressStyle()) {
            "line" -> views.musicProgress?.let {
                if (it.max != max) it.max = max
                if (it.progress != progress) it.progress = progress
            }
            "block" -> views.musicProgressBlock?.let {
                if (it.max != max) it.max = max
                if (it.progress != progress) it.progress = progress
            }
            "ring" -> views.musicProgressRing?.let {
                if (it.max != max) it.max = max
                if (it.progress != progress) it.progress = progress
            }
        }
    }

    private fun setTimelineText(view: TextView?, text: String) {
        if (view != null && view.text.toString() != text) view.text = text
    }

    private fun formatearTiempo(ms: Long): String {
        val t = ms / 1000
        val m = t / 60
        val s = t % 60
        return if (s < 10) "$m:0$s" else "$m:$s"
    }

    /** Cancela el avance y limpia el flag de arrastre (onStop/onDestroy). */
    fun detener() {
        progressJob?.cancel()
        progressJob = null
        cancelGesture()
        playbackIdentity = null
        pendingSeek.reset()
    }

    fun detach() {
        detener()
        // ViewCompat replaces null with a compat delegate; terminal cleanup removes it.
        views.musicProgressTouch?.let {
            it.setOnTouchListener(null)
            it.accessibilityDelegate = null
        }
        views.musicProgressRing?.let {
            it.setOnTouchListener(null)
            it.accessibilityDelegate = null
        }
    }

    private fun synchronizePlaybackIdentity(state: MusicManager.MusicState) {
        val identity = state.playbackIdentity()
        if (identity == playbackIdentity) return
        playbackIdentity = identity
        cancelGesture()
        pendingSeek.reset()
    }

    private fun cancelGesture() {
        gestureView?.parent?.requestDisallowInterceptTouchEvent(false)
        gestureView = null
        gestureIdentity = null
        progressSeekingByUser = false
    }

    private companion object {
        private const val SEEK_CONFIRM_TIMEOUT_MS = 2_500L
        private const val SEEK_CONFIRM_TOLERANCE_MS = 1_500L
        private const val ACCESSIBILITY_SEEK_STEPS = 20L
        private const val ACCESSIBILITY_MIN_STEP_MS = 5_000L
    }
}
