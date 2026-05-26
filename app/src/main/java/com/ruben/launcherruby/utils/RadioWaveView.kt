package com.ruben.launcherruby.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.media.audiofx.Visualizer
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.ruben.launcherruby.utils.AudioEnergyFilter
import kotlin.math.abs
import kotlin.math.sin

/**
 * RadioWaveView v3.0 — AC8257 / PowerVR GE8300 Ultra-Optimized
 * 
 * Mejoras v3.0:
 *  - Soporte para Gradientes Verticales dinámicos.
 *  - Color adaptativo para evitar pérdida de contraste con fondos variables.
 *  - Optimización de Shaders: se re-calculan solo cuando cambia el tamaño o el color.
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

    private var mode = Mode.STOPPED
    private var baseColor = Color.WHITE

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Paint para el borde sutil que garantiza visibilidad sobre cualquier fondo
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.parseColor("#40000000") // Negro muy traslúcido
    }

    private val rect = RectF()
    private var gradient: LinearGradient? = null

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

    /**
     * Establece el color base y genera un gradiente vertical automático.
     * Si el color es demasiado oscuro, se aclara para mantener contraste.
     */
    fun setColor(color: Int) {
        if (baseColor == color) return
        baseColor = color
        updateShader()
        invalidate()
    }

    private fun updateShader() {
        val h = height.toFloat()
        if (h <= 0f) return

        // Color superior: color base con algo más de brillo
        val hsv = FloatArray(3)
        Color.colorToHSV(baseColor, hsv)
        hsv[2] = (hsv[2] * 1.2f).coerceAtMost(1f) // +20% brillo
        val colorTop = Color.HSVToColor(hsv)

        // Color inferior: color base con algo más de saturación y menos brillo
        hsv[1] = (hsv[1] * 1.1f).coerceAtMost(1f)
        hsv[2] = (hsv[2] * 0.7f).coerceAtLeast(0.2f)
        val colorBottom = Color.HSVToColor(hsv)

        gradient = LinearGradient(
            0f, 0f, 0f, h,
            colorTop, colorBottom,
            Shader.TileMode.CLAMP
        )
        paint.shader = gradient
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateShader()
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
            
            // Variación de opacidad para dar profundidad, pero manteniendo el shader
            paint.alpha = (180 + (amp * 75f).toInt()).coerceIn(150, 255)
            
            canvas.drawRoundRect(rect, 4f, 4f, paint)
            // Opcional: Borde para legibilidad extrema si el fondo es similar al color de la barra
            canvas.drawRoundRect(rect, 4f, 4f, strokePaint)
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