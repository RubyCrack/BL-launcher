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

/**
 * RadioWaveView v2.0 — AC8257 / PowerVR GE8300 optimizado
 *
 * FIX #4 — 3× sin() × 28 barras eliminados del onDraw.
 *
 *   Problema original: simulatedAmplitude() ejecutaba 3 llamadas sin()
 *   por barra × 28 barras = 84 sin() por frame, a 60 fps en el Main Thread.
 *   Un Cortex-A53 sin FPU de doble precisión paga esto caro.
 *
 *   Solución: las 28 amplitudes se precalculan en ampTable[] por el
 *   ValueAnimator (sigue en Main Thread pero fuera del path crítico de
 *   onDraw). onDraw solo lee el array — cero operaciones trig.
 *   El animador corre a 30 fps (MS_POR_FRAME = 33ms), no a 60.
 *
 * FIX #11 — fft.clone() eliminado del callback nativo del Visualizer.
 *
 *   Problema original: cada callback allocaba un new ByteArray (1024 bytes),
 *   generando ~900 allocations/min en sesiones largas de música.
 *
 *   Solución: double-buffer fijo (fftBufA / fftBufB). El callback copia
 *   en el buffer inactivo con copyInto() y hace swap atómico de referencia.
 *   Cero alloc tras la inicialización.
 *
 * FIX #14 — postInvalidateOnAnimation() movido al animador.
 *
 *   Eliminado de onDraw. El animador es la única fuente de redraws en
 *   modo SIMULATED. En modo STOPPED no hay invalidaciones.
 *
 * Seguridad de hilos:
 *   - fftData @Volatile: escritura desde hilo nativo Visualizer,
 *     lectura desde hilo UI. El double-buffer garantiza que onDraw
 *     nunca lee un array a medio escribir.
 */
class RadioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { STOPPED, SIMULATED, VISUALIZER }

    @Volatile private var mode = Mode.STOPPED

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }

    private val rect = RectF()

    private val BAR_COUNT = 28
    private val GAP_RATIO = 0.35f

    // ── FIX #4 — Tabla de amplitudes precalculada ─────────────────────────
    // Escrita por el animador (Main Thread), leída por onDraw (Main Thread).
    // No necesita sincronización extra porque ambos corren en el mismo hilo.
    private val ampTable = FloatArray(BAR_COUNT) { 0.5f }
    private var phase    = 0f

    // Control de framerate del animador simulado (~30 fps)
    private val MS_POR_FRAME = 33L
    private var simAnimator: ValueAnimator? = null

    // ── FIX #11 — Double-buffer para FFT (cero alloc por callback) ────────
    private var fftBufA: ByteArray? = null
    private var fftBufB: ByteArray? = null
    @Volatile private var fftData: ByteArray? = null

    private var visualizer: Visualizer? = null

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
                        postInvalidate()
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
     * El ValueAnimator alimenta ampTable[] a ~30 fps;
     * onDraw solo lee el array — cero trig en el draw path.
     */
    fun iniciar() {
        detenerAnimadorSimulado()
        mode       = Mode.SIMULATED
        visibility = VISIBLE

        var ultimoFrameMs = 0L
        simAnimator = ValueAnimator.ofFloat(0f, Float.MAX_VALUE).apply {
            duration     = Long.MAX_VALUE
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val ahora = System.currentTimeMillis()
                if (ahora - ultimoFrameMs >= MS_POR_FRAME) {
                    ultimoFrameMs = ahora
                    // FIX #4 — trig aquí, fuera del hot path de onDraw
                    phase += 0.07f
                    recalcAmpTable()
                    // FIX #14 — la única fuente de invalidate en modo SIMULATED
                    invalidate()
                }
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
        invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onDetachedFromWindow() {
        detenerAnimadorSimulado()
        releaseVisualizer()
        super.onDetachedFromWindow()
    }

    // ── Dibujado ──────────────────────────────────────────────────────────
    //
    // FIX #4 — onDraw ya no ejecuta ninguna operación trigonométrica.
    //           Solo lee ampTable[] (SIMULATED) o fftData[] (VISUALIZER).
    // FIX #14 — No hay postInvalidate ni postInvalidateOnAnimation aquí.

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        val totalGap = w * GAP_RATIO
        val barW     = (w - totalGap) / BAR_COUNT
        val gap      = totalGap / (BAR_COUNT - 1)

        for (i in 0 until BAR_COUNT) {
            val amp  = amplitudeFor(i)
            val barH = (amp * (h - 8f)).coerceAtLeast(6f)
            val x    = i * (barW + gap)
            val y    = (h - barH) / 2f
            rect.set(x, y, x + barW, y + barH)
            paint.alpha = (100 + (amp * 155f).toInt()).coerceIn(80, 255)
            canvas.drawRoundRect(rect, 4f, 4f, paint)
        }
        // FIX #14 — Sin phase++, sin postInvalidateOnAnimation aquí.
    }

    // ── Privado ───────────────────────────────────────────────────────────

    /**
     * FIX #4 — Precalcula ampTable[] con las 84 operaciones trig.
     * Se llama desde el animador (~30 fps), nunca desde onDraw.
     */
    private fun recalcAmpTable() {
        val p = phase
        for (i in 0 until BAR_COUNT) {
            val t = p + i * 0.55f
            ampTable[i] = abs(
                sin(t) * 0.45f
                        + sin(t * 1.8f + 1f) * 0.3f
                        + sin(t * 0.6f + 2f) * 0.25f
            )
        }
    }

    private fun amplitudeFor(index: Int): Float = when (mode) {
        Mode.VISUALIZER -> {
            val data = fftData
            if (data != null) {
                val i = (index * (data.size / 2) / BAR_COUNT)
                    .coerceIn(0, data.size / 2 - 1)
                (abs(data[i].toInt()) / 128f).coerceIn(0.05f, 1f)
            } else {
                ampTable[index]
            }
        }
        Mode.SIMULATED -> ampTable[index]   // FIX #4 — solo lectura de array
        Mode.STOPPED   -> 0.08f + (index % 3) * 0.02f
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