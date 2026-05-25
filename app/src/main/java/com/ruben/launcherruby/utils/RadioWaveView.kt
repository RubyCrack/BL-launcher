package com.ruben.launcherruby.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.audiofx.Visualizer
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin
import com.ruben.launcherruby.utils.AudioEnergyFilter

/**
 * RadioWaveView v2.3 — AC8257 / PowerVR GE8300 optimizado
 *
 * FIX #4  — 3× sin() × 28 barras eliminados del onDraw (v2.0).
 * FIX #11 — double-buffer FFT, cero alloc por callback (v2.0).
 * FIX #14 — postInvalidate movido al animador, fuera de onDraw (v2.0).
 *
 * FIX v2.1:
 *   - Throttle manual eliminado; animador con duración fija + LinearInterpolator.
 *   - onWindowVisibilityChanged pausa simAnimator y deshabilita el Visualizer
 *     nativo cuando la vista no es visible.
 *   - detener(): invalidate() solo si la vista está adjunta y visible.
 *   - amplitudeFor(): fftData capturado una sola vez fuera del bucle de onDraw.
 *   - BAR_COUNT, GAP_RATIO y PHASE_STEP movidos a companion object.
 *
 * FIX v2.2:
 *   - AudioEnergyFilter integrado: postInvalidate() en onFftDataCapture gateado
 *     por AudioEnergyFilter.analyze(). Silencio y sonidos de sistema descartados
 *     antes de llegar al Main Thread.
 *
 * FIX v2.3:
 *   - @Volatile eliminado de [mode]. Todas las escrituras y lecturas de [mode]
 *     ocurren en el UI thread (iniciar, detener, iniciarConVisualizer,
 *     onWindowVisibilityChanged, onDetachedFromWindow, onDraw). El callback
 *     nativo del Visualizer no lee [mode] — solo [fftData], que sigue siendo
 *     @Volatile porque sí cruza hilos. La barrera de memoria que @Volatile
 *     imponía en cada acceso a [mode] era innecesaria y tiene coste medible
 *     en el Cortex-A53 (pipeline in-order sin store buffer especulativo).
 */
class RadioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { STOPPED, SIMULATED, VISUALIZER }

    companion object {
        private const val BAR_COUNT  = 28
        private const val GAP_RATIO  = 0.35f
        private const val PHASE_STEP = 0.07f
    }

    // FIX v2.3: @Volatile eliminado — solo accedido desde el UI thread.
    private var mode = Mode.STOPPED

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }

    private val rect = RectF()

    // ── FIX #4 — Tabla de amplitudes precalculada ─────────────────────────
    private val ampTable = FloatArray(BAR_COUNT) { 0.5f }
    private var phase    = 0f

    private var simAnimator: ValueAnimator? = null

    // ── FIX #11 — Double-buffer para FFT (cero alloc por callback) ────────
    private var fftBufA: ByteArray? = null
    private var fftBufB: ByteArray? = null
    @Volatile private var fftData: ByteArray? = null   // cruza hilos → @Volatile necesario

    // FIX: Cachear el tamaño medio para evitar división por 2 en cada iteración de onDraw
    private var cachedHalfSize = 0

    private var visualizer: Visualizer? = null

    // ── FIX v2.2 — Filtro de audio musical ───────────────────────────────
    val energyFilter = AudioEnergyFilter()

    // ── API pública ───────────────────────────────────────────────────────

    fun setColor(color: Int) {
        paint.color = color
        invalidate()
    }

    fun iniciarConVisualizer(audioSessionId: Int) {
        detener()
        try {
            val v = Visualizer(audioSessionId)
            val bufSize = Visualizer.getCaptureSizeRange()[1]

            fftBufA = ByteArray(bufSize)
            fftBufB = ByteArray(bufSize)
            fftData = fftBufA
            cachedHalfSize = bufSize / 2

            v.captureSize = bufSize
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        vis: Visualizer, waveform: ByteArray, samplingRate: Int
                    ) = Unit

                    override fun onFftDataCapture(
                        vis: Visualizer, fft: ByteArray, samplingRate: Int
                    ) {
                        // Hilo nativo del Visualizer — solo toca fftData (@Volatile)
                        val dest = if (fftData === fftBufA) fftBufB!! else fftBufA!!
                        fft.copyInto(dest)
                        fftData = dest
                        // FIX v2.2 — descartar silencio y sonidos de sistema
                        if (energyFilter.analyze(dest)) postInvalidate()
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                false,
                true
            )
            v.enabled  = true
            visualizer = v
            mode       = Mode.VISUALIZER
        } catch (_: Exception) {
            iniciar()
            return
        }
        visibility = VISIBLE
    }

    fun iniciar() {
        detenerAnimadorSimulado()
        mode       = Mode.SIMULATED
        visibility = VISIBLE

        simAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration     = 20_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase += PHASE_STEP
                recalcAmpTable()
                invalidate()
            }
            start()
        }
    }

    fun detener() {
        mode = Mode.STOPPED
        detenerAnimadorSimulado()
        fftData = null
        releaseVisualizer()
        energyFilter.reset()
        if (isAttachedToWindow && visibility == VISIBLE) invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val visible = visibility == VISIBLE
        when (mode) {
            Mode.SIMULATED  -> if (visible) simAnimator?.resume() else simAnimator?.pause()
            Mode.VISUALIZER -> runCatching { visualizer?.enabled = visible }
            Mode.STOPPED    -> Unit
        }
    }

    override fun onDetachedFromWindow() {
        detenerAnimadorSimulado()
        releaseVisualizer()
        super.onDetachedFromWindow()
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        val totalGap = w * GAP_RATIO
        val barW     = (w - totalGap) / BAR_COUNT
        val gap      = totalGap / (BAR_COUNT - 1)

        // Una sola lectura @Volatile por frame en lugar de 28
        val currentFft = if (mode == Mode.VISUALIZER) fftData else null

        for (i in 0 until BAR_COUNT) {
            val amp  = amplitudeFor(i, currentFft)
            val barH = (amp * (h - 8f)).coerceAtLeast(6f)
            val x    = i * (barW + gap)
            val y    = (h - barH) / 2f
            rect.set(x, y, x + barW, y + barH)
            paint.alpha = (100 + (amp * 155f).toInt()).coerceIn(80, 255)
            canvas.drawRoundRect(rect, 4f, 4f, paint)
        }
    }

    // ── Privado ───────────────────────────────────────────────────────────

    private fun recalcAmpTable() {
        val p = phase
        for (i in 0 until BAR_COUNT) {
            val t = p + i * 0.55f
            ampTable[i] = abs(
                sin(t)               * 0.45f
                        + sin(t * 1.8f + 1f) * 0.3f
                        + sin(t * 0.6f + 2f) * 0.25f
            )
        }
    }

    private fun amplitudeFor(index: Int, currentFft: ByteArray?): Float = when {
        currentFft != null -> {
            // FIX: Usar cachedHalfSize pre-calculado para evitar redundancia
            val i = (index * cachedHalfSize / BAR_COUNT)
                .coerceIn(0, cachedHalfSize - 1)
            (abs(currentFft[i].toInt()) / 128f).coerceIn(0.05f, 1f)
        }
        mode == Mode.SIMULATED -> ampTable[index]
        else                   -> 0.08f + (index % 3) * 0.02f
    }

    private fun detenerAnimadorSimulado() {
        simAnimator?.cancel()
        simAnimator = null
    }

    private fun releaseVisualizer() {
        runCatching { visualizer?.enabled = false }
        runCatching { visualizer?.release() }
        visualizer = null
        fftBufA = null
        fftBufB = null
    }
}