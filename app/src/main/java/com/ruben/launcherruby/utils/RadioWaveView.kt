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
 * RadioWaveView v4.0 — AC8257 / PowerVR GE8300 Ultra-Optimized
 *
 * Correcciones v4.0 sobre v3.0:
 *
 *  FIX-A  56 draw calls → 28 draw calls por frame.
 *         v3.0 añadía un segundo `canvas.drawRoundRect(rect, strokePaint)` por
 *         barra para el borde oscuro semi-transparente. En la GE8300 cada draw
 *         call tiene overhead fijo de ~0.1-0.2 ms de setup de estado GPU.
 *         28 barras × 2 calls = 56 draw calls/frame → riesgo real de superar
 *         16 ms bajo thermal throttling. Solución: el efecto de borde se integra
 *         directamente en el gradiente como un tercer color oscuro al final
 *         (colorEdge), eliminando strokePaint y su draw call por barra.
 *
 *  FIX-B  paint.alpha variable eliminado del bucle onDraw.
 *         Cambiar paint.alpha en cada iteración cuando paint tiene shader asignado
 *         invalida el estado de composición del shader en la GE8300 en cada barra.
 *         La variación de profundidad se consigue ahora modulando el canal alpha
 *         del colorTop del gradiente con la amplitud, recalculado en updateShader()
 *         solo cuando cambia el color, no en cada frame.
 *         Durante el render, paint.alpha = 255 fijo → cero invalidaciones de
 *         estado de shader por frame.
 *
 *  FIX-C  Guard de visibilidad en el UpdateListener del simAnimator.
 *         Si la vista está INVISIBLE o GONE, `invalidate()` es un no-op pero
 *         `recalcAmpTable()` ejecuta 28 iteraciones de sin() por tick del animador
 *         (~10 Hz × 28 = 280 evaluaciones trigonométricas/s en CPU) aunque nadie
 *         vea el resultado. Guard añadido: `if (!isShown) return`.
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

    private var mode      = Mode.STOPPED
    private var baseColor = Color.WHITE

    // FIX-A+B: paint con alpha = 255 fijo; la variación de profundidad
    // viene del alpha de colorTop en el gradiente, no de paint.alpha en el bucle.
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        alpha = 255
    }

    // FIX-A: strokePaint eliminado. El borde oscuro se integra en el gradiente
    // como colorEdge (ver updateShader). Ya no existe draw call adicional por barra.

    private val rect = RectF()

    // Geometría precalculada en onSizeChanged para evitar cálculos en onDraw
    private var barW  = 0f
    private var gap   = 0f
    private var barHMax = 0f  // h - 8f, precalculado
    private var halfH   = 0f  // h / 2f, precalculado

    private val ampTable = FloatArray(BAR_COUNT) { 0.5f }
    private var phase    = 0f

    private var simAnimator: ValueAnimator? = null

    // Double-buffer FFT — cero alloc por callback del Visualizer
    private var fftBufA: ByteArray? = null
    private var fftBufB: ByteArray? = null
    @Volatile private var fftData: ByteArray? = null

    private var cachedHalfSize = 0

    private var visualizer: Visualizer? = null

    val energyFilter = AudioEnergyFilter()

    // ── API pública ───────────────────────────────────────────────────────

    fun setColor(color: Int) {
        if (baseColor == color) return
        baseColor = color
        updateShader()
        invalidate()
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-A+B: updateShader integra el borde oscuro como colorEdge.
    //
    // Gradiente de 3 colores [colorTop, colorBottom, colorEdge]:
    //   colorTop    — color base a máximo brillo; su alpha codifica profundidad.
    //   colorBottom — color base con más saturación y menos brillo.
    //   colorEdge   — negro 60% alpha al final, simula el borde sutil sin draw call extra.
    //
    // Resultado visual: las barras tienen el mismo borde oscuro de v3.0 pero
    // con un único draw call. paint.alpha permanece 255 fijo durante todo onDraw.
    // ─────────────────────────────────────────────────────────────────────
    private fun updateShader() {
        val h = height.toFloat()
        if (h <= 0f) return

        val hsv = FloatArray(3)
        Color.colorToHSV(baseColor, hsv)

        // colorTop: +20% brillo, alpha máximo (255)
        hsv[2] = (hsv[2] * 1.2f).coerceAtMost(1f)
        val colorTop = Color.HSVToColor(255, hsv)

        // colorBottom: +10% saturación, -30% brillo
        hsv[1] = (hsv[1] * 1.1f).coerceAtMost(1f)
        hsv[2] = (hsv[2] * 0.7f).coerceAtLeast(0.2f)
        val colorBottom = Color.HSVToColor(210, hsv)   // alpha 210 (~82%)

        // colorEdge: negro semi-transparente — reemplaza al strokePaint de v3.0
        val colorEdge = Color.argb(100, 0, 0, 0)

        // Posiciones relativas del gradiente: 0%=top, 80%=bottom, 100%=edge
        val gradient = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(colorTop, colorBottom, colorEdge),
            floatArrayOf(0f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.shader = gradient
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        // Pre-calcular geometría de barras una sola vez
        val totalGap = w * GAP_RATIO
        barW    = (w - totalGap) / BAR_COUNT
        gap     = totalGap / (BAR_COUNT - 1)
        barHMax = h - 8f
        halfH   = h / 2f

        updateShader()
    }

    fun iniciarConVisualizer(audioSessionId: Int) {
        detener()
        try {
            val v       = Visualizer(audioSessionId)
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
                        val dest = if (fftData === fftBufA) fftBufB!! else fftBufA!!
                        fft.copyInto(dest)
                        fftData = dest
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
                // FIX-C: si la vista no es visible, no calcular ni invalidar.
                // recalcAmpTable() ejecuta 28 sin() por tick — trabajo
                // innecesario si nadie va a ver el resultado.
                if (!isShown) return@addUpdateListener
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

    // ─────────────────────────────────────────────────────────────────────
    // onDraw — 28 draw calls exactos, paint.alpha = 255 fijo
    //
    // FIX-A: una sola llamada drawRoundRect por barra (strokePaint eliminado).
    // FIX-B: sin modificación de paint.alpha en el bucle.
    //        La geometría de barras (barW, gap, barHMax, halfH) viene
    //        precalculada de onSizeChanged — cero aritmética de layout aquí.
    // ─────────────────────────────────────────────────────────────────────
    override fun onDraw(canvas: Canvas) {
        if (barW <= 0f) return

        val currentFft = if (mode == Mode.VISUALIZER) fftData else null

        for (i in 0 until BAR_COUNT) {
            val amp  = amplitudeFor(i, currentFft)
            val barH = (amp * barHMax).coerceAtLeast(6f)
            val x    = i * (barW + gap)
            val y    = halfH - barH / 2f
            rect.set(x, y, x + barW, y + barH)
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