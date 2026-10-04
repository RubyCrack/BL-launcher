package com.ruben.launcherruby.ui.home.music

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.SeekBar
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PendingSeekTracker
import com.ruben.launcherruby.features.music.policy.PlaybackPositionEstimator
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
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
    private var lastMaxDuration = -1L
    private var progressSeekingByUser = false
    private val pendingSeek = PendingSeekTracker(SEEK_CONFIRM_TIMEOUT_MS, SEEK_CONFIRM_TOLERANCE_MS)

    fun actualizarProgreso(state: MusicManager.MusicState) {
        actualizarSeekProgreso(state)
        lastMaxDuration = actualizarBarrasProgreso(state, lastMaxDuration)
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
                lastMaxDuration = actualizarBarrasProgreso(latestState, lastMaxDuration)
            }
        }
    }

    private fun actualizarBarrasProgreso(s: MusicManager.MusicState, lastMaxDuration: Long): Long {
        if (progressSeekingByUser) return lastMaxDuration
        if (s.duracion <= 0L) {
            clearTimeline()
            return -1L
        }
        val duracionInt = s.duracion.toInt()
        if (s.duracion != lastMaxDuration) {
            views.musicProgress?.max = duracionInt
            views.musicProgressBlock?.max = duracionInt
            views.musicProgressRing?.max = duracionInt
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
        val actual = pendingSeek.displayOverride(s.posicion, nowMs) ?: estimated
        val actualInt = actual.toInt()
        views.musicProgress?.progress = actualInt
        views.musicProgressBlock?.progress = actualInt
        views.musicProgressRing?.progress = actualInt
        setTimelineText(views.txtTimeCurrent, formatearTiempo(actual))
        setTimelineText(views.txtTimeTotal, formatearTiempo(s.duracion))
        return s.duracion
    }

    private fun clearTimeline() {
        pendingSeek.reset()
        views.musicProgress?.progress = 0
        views.musicProgressBlock?.progress = 0
        views.musicProgressRing?.progress = 0
        lastMaxDuration = -1L
        setTimelineText(views.txtTimeCurrent, "")
        setTimelineText(views.txtTimeTotal, "")
    }

    fun actualizarSeekProgreso(state: MusicManager.MusicState) {
        val soportado = isSeekProgresoActivo(state)
        views.musicProgressTouch?.visibility = if (soportado) View.VISIBLE else View.GONE
        views.musicProgressTouch?.isEnabled = soportado
        views.musicProgressRing?.isEnabled = soportado
        if (!soportado) progressSeekingByUser = false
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
                    event.actionMasked == MotionEvent.ACTION_DOWN &&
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

                if (!musicManager.seekTo(targetMs)) return false
                pendingSeek.start(targetMs, SystemClock.elapsedRealtime())
                mostrarPreviewSeek(targetMs, state.duracion)
                host.performClick()
                return true
            }
        })
    }

    private fun manejarTouchSeekProgreso(view: View, event: MotionEvent): Boolean {
        val state = currentState() ?: return false
        if (!isSeekProgresoActivo(state)) return false
        val targetMs = calcularSeekDesdeTouch(event.x, view.width, state.duracion)

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                progressSeekingByUser = true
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
                progressSeekingByUser = false
                view.parent?.requestDisallowInterceptTouchEvent(false)
                view.performClick()
                if (musicManager.seekTo(targetMs)) {
                    val now = SystemClock.elapsedRealtime()
                    pendingSeek.start(targetMs, now)
                    mostrarPreviewSeek(targetMs, state.duracion)
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                progressSeekingByUser = false
                view.parent?.requestDisallowInterceptTouchEvent(false)
                actualizarBarrasProgreso(state, -1L)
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
        val max = durationMs.toInt()
        val progress = positionMs.coerceIn(0L, durationMs).toInt()
        views.musicProgress?.max = max
        views.musicProgressBlock?.max = max
        views.musicProgressRing?.max = max
        views.musicProgress?.progress = progress
        views.musicProgressBlock?.progress = progress
        views.musicProgressRing?.progress = progress
        views.txtTimeCurrent?.text = formatearTiempo(positionMs)
        views.txtTimeTotal?.text = formatearTiempo(durationMs)
    }

    private fun setTimelineText(view: android.widget.TextView?, text: String) {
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
        progressSeekingByUser = false
        pendingSeek.reset()
        lastMaxDuration = -1L
    }

    private companion object {
        private const val SEEK_CONFIRM_TIMEOUT_MS = 2_500L
        private const val SEEK_CONFIRM_TOLERANCE_MS = 1_500L
        private const val ACCESSIBILITY_SEEK_STEPS = 20L
        private const val ACCESSIBILITY_MIN_STEP_MS = 5_000L
    }
}
