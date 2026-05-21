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
 * RadioWaveView v2.2 — AC8257 / PowerVR GE8300 optimizado
 *
 * FIX #4  — 3× sin() × 28 barras eliminados del onDraw (v2.0).
 * FIX #11 — double-buffer FFT, cero alloc por callback (v2.0).
 * FIX #14 — postInvalidate movido al animador, fuera de onDraw (v2.0).
 *
 * FIX v2.1:
 *   - Throttle manual (ultimoFrameMs + currentTimeMillis) eliminado.
 *     Sustituido por un animador con duración fija + LinearInterpolator,
 *     consistente con AnimatedGradientView v2.1. Sin jitter.
 *   - onWindowVisibilityChanged: pausa simAnimator (SIMULATED) y
 *     deshabilita el Visualizer nativo (VISUALIZER) cuando la vista
 *     no es visible. En el Cortex-A53, el animador seguía quemando
 *     CPU e invalidando vistas aunque la pantalla estuviese apagada.
 *   - detener(): invalidate() solo si la vista está adjunta y visible.
 *   - amplitudeFor(): fftData capturado una sola vez fuera del bucle
 *     de onDraw, eliminando 27 lecturas @Volatile redundantes por frame.
 *   - BAR_COUNT, GAP_RATIO y PHASE_STEP movidos a companion object
 *     como const val (no dependen del estado de la instancia).
 *   - Visualizer se deshabilita en onWindowVisibilityChanged para
 *     detener los callbacks nativos cuando la vista no es visible.
 *
 * FIX v2.2 — AudioEnergyFilter integrado:
 *   - postInvalidate() en onFftDataCapture ahora está gateado por
 *     AudioEnergyFilter.analyze(). Si el buffer contiene silencio o
 *     un sonido de sistema (notificación, pitido de UI, aviso GPS),
 *     el frame se descarta antes de llegar al Main Thread.
 *   - Las ondas solo se mueven cuando hay audio musical real.
 *   - Cero allocations adicionales: el filtro trabaja in-place sobre
 *     el buffer ya existente del double-buffer (FIX #11).
 *   - energyFilter expuesto como propiedad para ajuste fino externo.
 */
class RadioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { STOPPED, SIMULATED, VISUALIZER }

    companion object {
        // FIX v2.1 — constantes de clase, no de instancia
        private const val BAR_COUNT  = 28
        private const val GAP_RATIO  = 0.35f
        // Incremento de phase por frame a ~30 fps para mantener la velocidad
        // visual equivalente al 0.07f × cada 33ms del código anterior
        private const val PHASE_STEP = 0.07f
    }

    @Volatile private var mode = Mode.STOPPED

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }

    private val rect = RectF()

    // ── FIX #4 — Tabla de amplitudes precalculada ─────────────────────────
    // Escrita por el animador (Main Thread), leída por onDraw (Main Thread).
    private val ampTable = FloatArray(BAR_COUNT) { 0.5f }
    private var phase    = 0f

    private var simAnimator: ValueAnimator? = null

    // ── FIX #11 — Double-buffer para FFT (cero alloc por callback) ────────
    private var fftBufA: ByteArray? = null
    private var fftBufB: ByteArray? = null
    @Volatile private var fftData: ByteArray? = null

    private var visualizer: Visualizer? = null

    // ── FIX v2.2 — Filtro de audio musical ───────────────────────────────
    // Expuesto como propiedad para permitir ajuste fino desde HomeActivity
    // en caso de que una app de radio específica necesite parámetros distintos.
    // Ejemplo: radioWaveView?.energyFilter?.holdFrames = 25
    val energyFilter = AudioEnergyFilter()

    // ── API pública ───────────────────────────────────────────────────────

    fun setColor(color: Int) {
        paint.color = color
        invalidate()
    }

    /**
     * Inicia el Visualizer real con el audioSessionId dado (0 = sesión global).
     * Si falla (sin permiso RECORD_AUDIO), hace fallback a animación simulada.
     */
    fun iniciarConVisualizer(audioSessionId: Int) {
        detener()
        try {
            val v = Visualizer(audioSessionId)
            val bufSize = Visualizer.getCaptureSizeRange()[1]

            // FIX #11 — Reservar los dos buffers con el tamaño real del Visualizer
            fftBufA = ByteArray(bufSize)
            fftBufB = ByteArray(bufSize)
            fftData = fftBufA

            v.captureSize = bufSize
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        vis: Visualizer, waveform: ByteArray, samplingRate: Int
                    ) = Unit

                    override fun onFftDataCapture(
                        vis: Visualizer, fft: ByteArray, samplingRate: Int
                    ) {
                        // FIX #11 — copyInto en lugar de clone(): cero alloc
                        val dest = if (fftData === fftBufA) fftBufB!! else fftBufA!!
                        fft.copyInto(dest)
                        fftData = dest     // swap atómico (@Volatile)
                        // FIX v2.2 — solo propagar al Main Thread si hay audio musical.
                        // El filtro descarta silencio y sonidos de sistema (notificaciones,
                        // pitidos de UI, avisos GPS) antes de disparar un draw pass.
                        // Cero allocations: trabaja in-place sobre el buffer ya existente.
                        if (energyFilter.analyze(dest)) postInvalidate()
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                false,  // waveform
                true    // fft
            )
            v.enabled  = true
            visualizer = v
            mode       = Mode.VISUALIZER
        } catch (_: Exception) {
            // Sin permiso o audioSession inválido → fallback simulado
            iniciar()
            return
        }
        visibility = VISIBLE
    }

    /**
     * Inicia la animación simulada (sin permiso de audio).
     *
     * FIX v2.1 — eliminado el throttle manual con currentTimeMillis.
     * El animador tiene duración fija (20s por ciclo completo de phase)
     * y LinearInterpolator, igual que AnimatedGradientView v2.1.
     * recalcAmpTable() se llama en cada listener — fuera del hot path de onDraw.
     */
    fun iniciar() {
        detenerAnimadorSimulado()
        mode       = Mode.SIMULATED
        visibility = VISIBLE

        simAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration     = 20_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                // FIX #4 — trig aquí, fuera del hot path de onDraw
                phase += PHASE_STEP
                recalcAmpTable()
                // FIX #14 — única fuente de invalidate en modo SIMULATED
                invalidate()
            }
            start()
        }
    }

    /** Detiene todo y libera recursos del Visualizer. */
    fun detener() {
        mode = Mode.STOPPED
        detenerAnimadorSimulado()
        fftData = null
        releaseVisualizer()
        energyFilter.reset()   // FIX v2.2 — limpiar energía residual del ciclo anterior
        // FIX v2.1 — invalidate() solo si la vista está adjunta y visible;
        // evita un draw pass inútil cuando se llama con la vista oculta o
        // durante el teardown de la Activity.
        if (isAttachedToWindow && visibility == VISIBLE) invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    /**
     * FIX v2.1 — Pausa/reanuda según visibilidad para no quemar CPU
     * en el Cortex-A53 cuando la pantalla está apagada o la vista oculta.
     *
     * SIMULATED:  pausa/reanuda el ValueAnimator.
     * VISUALIZER: deshabilita/habilita el Visualizer nativo para detener
     *             los callbacks nativos + postInvalidate() innecesarios.
     */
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
    //
    // FIX #4  — Sin operaciones trigonométricas. Solo lectura de arrays.
    // FIX #14 — Sin postInvalidate ni postInvalidateOnAnimation aquí.
    // FIX v2.1 — fftData capturado una vez fuera del bucle (una sola
    //            lectura @Volatile por frame en lugar de 28).

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        val totalGap = w * GAP_RATIO
        val barW     = (w - totalGap) / BAR_COUNT
        val gap      = totalGap / (BAR_COUNT - 1)

        // FIX v2.1 — captura única de fftData: elimina 27 lecturas @Volatile
        // redundantes (una por barra adicional) en modo VISUALIZER.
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

    /**
     * FIX #4 — Precalcula ampTable[] con las operaciones trig.
     * Se llama desde el animador (~30 fps), nunca desde onDraw.
     */
    private fun recalcAmpTable() {
        val p = phase
        for (i in 0 until BAR_COUNT) {
            val t = p + i * 0.55f
            ampTable[i] = abs(
                sin(t)            * 0.45f
                        + sin(t * 1.8f + 1f) * 0.3f
                        + sin(t * 0.6f + 2f) * 0.25f
            )
        }
    }

    /**
     * FIX v2.1 — Recibe currentFft como parámetro para evitar releer
     * la propiedad @Volatile en cada una de las 28 iteraciones del bucle.
     */
    private fun amplitudeFor(index: Int, currentFft: ByteArray?): Float = when {
        currentFft != null -> {
            val i = (index * (currentFft.size / 2) / BAR_COUNT)
                .coerceIn(0, currentFft.size / 2 - 1)
            (abs(currentFft[i].toInt()) / 128f).coerceIn(0.05f, 1f)
        }
        mode == Mode.SIMULATED -> ampTable[index]
        else                   -> 0.08f + (index % 3) * 0.02f   // STOPPED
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