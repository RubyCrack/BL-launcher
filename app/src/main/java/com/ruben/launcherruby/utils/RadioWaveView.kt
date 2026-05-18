package com.ruben.launcherruby.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.audiofx.Visualizer
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * RadioWaveView — visualizador de barras para radio/música.
 *
 * Modos:
 *  - Visualizer real (FFT del sistema de audio)
 *  - Animación simulada (fallback si no hay permiso RECORD_AUDIO)
 *  - Estático (barras mínimas cuando está detenido)
 *
 * Hilo-seguridad:
 *  - [fftData] marcado @Volatile: el callback del Visualizer corre en hilo nativo
 *    y onDraw corre en el hilo de UI → sin @Volatile podría leerse un array inconsistente.
 */
class RadioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { STOPPED, SIMULATED, VISUALIZER }

    private var mode = Mode.STOPPED

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
    }

    private var phase = 0f
    private val rect  = RectF()

    private val BAR_COUNT = 28
    private val GAP_RATIO = 0.35f

    // @Volatile: escritura desde hilo nativo del Visualizer, lectura desde hilo UI
    @Volatile private var fftData: ByteArray? = null

    private var visualizer: Visualizer? = null

    // ── API pública ───────────────────────────────────────────────────────

    fun setColor(color: Int) {
        paint.color = color
        invalidate()
    }

    /** Inicia el visualizer real con el audioSessionId dado (0 = sesión global). */
    fun iniciarConVisualizer(audioSessionId: Int) {
        detener()
        try {
            visualizer = Visualizer(audioSessionId).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1]
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(v: Visualizer, waveform: ByteArray, samplingRate: Int) = Unit
                        override fun onFftDataCapture(v: Visualizer, fft: ByteArray, samplingRate: Int) {
                            fftData = fft.clone()   // hilo nativo → @Volatile garantiza visibilidad
                            postInvalidate()
                        }
                    },
                    Visualizer.getMaxCaptureRate() / 2,
                    false,  // waveform
                    true    // fft
                )
                enabled = true
            }
            mode = Mode.VISUALIZER
        } catch (_: Exception) {
            // Sin permiso o audioSession inválido → animación simulada
            iniciar()
            return
        }
        visibility = VISIBLE
    }

    /** Inicia la animación simulada (sin permiso de audio). */
    fun iniciar() {
        mode = Mode.SIMULATED
        visibility = VISIBLE
        invalidate()
    }

    /** Detiene todo y libera recursos del Visualizer. */
    fun detener() {
        mode = Mode.STOPPED
        fftData = null
        releaseVisualizer()
        invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onDetachedFromWindow() {
        releaseVisualizer()
        super.onDetachedFromWindow()
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return

        val totalGap = w * GAP_RATIO
        val barW = (w - totalGap) / BAR_COUNT
        val gap  = totalGap / (BAR_COUNT - 1)

        for (i in 0 until BAR_COUNT) {
            val amp = amplitudeFor(i)
            val barH = (amp * (h - 8f)).coerceAtLeast(6f)
            val x = i * (barW + gap)
            val y = (h - barH) / 2f
            rect.set(x, y, x + barW, y + barH)
            paint.alpha = (100 + (amp * 155f).toInt()).coerceIn(80, 255)
            canvas.drawRoundRect(rect, 4f, 4f, paint)
        }

        if (mode == Mode.SIMULATED) {
            phase += 0.07f
            postInvalidateOnAnimation()
        }
    }

    // ── Privado ───────────────────────────────────────────────────────────

    private fun amplitudeFor(index: Int): Float = when (mode) {
        Mode.VISUALIZER -> {
            val data = fftData
            if (data != null) {
                val i = (index * (data.size / 2) / BAR_COUNT).coerceIn(0, data.size / 2 - 1)
                (abs(data[i].toInt()) / 128f).coerceIn(0.05f, 1f)
            } else {
                simulatedAmplitude(index)
            }
        }
        Mode.SIMULATED -> simulatedAmplitude(index)
        Mode.STOPPED   -> 0.08f + (index % 3) * 0.02f
    }

    private fun simulatedAmplitude(i: Int): Float {
        val t = phase + i * 0.55f
        return abs(sin(t) * 0.45f + sin(t * 1.8f + 1f) * 0.3f + sin(t * 0.6f + 2f) * 0.25f)
    }

    private fun releaseVisualizer() {
        runCatching { visualizer?.enabled = false }
        runCatching { visualizer?.release() }
        visualizer = null
    }
}