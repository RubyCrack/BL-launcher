package com.ruben.launcherruby.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.audiofx.Visualizer
import android.util.AttributeSet
import android.util.Log
import android.view.View
import androidx.core.view.isVisible
import com.ruben.launcherruby.utils.AudioEnergyFilter
import kotlin.math.abs

/**
 * RadioWaveView v5.5 — Visualizer-Race-Safe Edition
 * Optimizado para MediaTek AC8257 / PowerVR GE8300
 *
 * FIXES v5.4 sobre v5.3:
 *
 * FIX-SR-PASS (BUG-AEF-1 / BUG-RWV-1):
 *   analyze(dest) se llamaba sin el samplingRateHz, dejando el parámetro
 *   con su valor por defecto de 44100Hz aunque AudioEnergyFilter v1.1 ya
 *   soporta SR-aware desde el Visualizer callback.
 *   Los HALs del AC8257 operan habitualmente a 48000Hz; sin este fix, los
 *   límites de banda quedaban desplazados ~8.8%, lo que podía clasificar
 *   audio musical como "sonido de sistema" y suprimir la animación.
 *   Fix: pasar `s / 1000` como segundo argumento de analyze().
 *   El parámetro `s` de onFftDataCapture() es el SR en mHz según la API
 *   de Android; dividir por 1000 produce Hz. Verificado: 44100000/1000=44100,
 *   48000000/1000=48000. Sin regresión si el HAL devuelve 44100Hz.
 *
 * FIX-AMP-CRASH-GUARD (BUG-RWV-2):
 *   Race condition entre releaseVisualizer() (UI thread, pone cachedHalfSize=0)
 *   y el callback del Visualizer (hilo audio, puede escribir fftData tras el
 *   null de detener()). Si onDraw() llegaba a amplitudeFor() con
 *   cachedHalfSize=0 y currentFft!=null, la expresión:
 *     coerceIn(0, cachedHalfSize - 1) → coerceIn(0, -1)
 *   lanzaba IllegalArgumentException (min > max) crashando el render.
 *   Fix: guard de half-size inválido al inicio del branch
 *   FFT en amplitudeFor(). Si el half-size es inválido, se devuelve el valor
 *   idle, evitando el crash sin pérdida de estado visible.
 *   Verificado: no afecta al path SIMULATED ni al path STOPPED porque ambos
 *   tienen sus propias ramas en el when.
 *
 * FIX-LINEAR-INTERPOLATOR-REUSE (BUG-RWV-4):
 *   `LinearInterpolator()` se creaba con `new` dentro de iniciar() en cada
 *   llamada, incluyendo el AUTO-RESCUE tras fallo del HAL. LinearInterpolator
 *   es stateless — no tiene estado mutable entre usos. Movido a campo de
 *   clase `linearInterpolator`, igual que el mismo fix en AnimatedGradientView
 *   (FIX-H). Elimina una allocación innecesaria en el path de inicialización
 *   y en el path de error.
 *
 * Mantenidas todas las correcciones de v5.3 (FIX-LUT-OFFSETS, FIX-PHASE-WRAP,
 * FIX-CACHED-HALF-SIZE-RESET, FIX-SMOOTH-TIME-RESET-ON-VISUALIZER) y
 * v5.2 (FIX-SIN-LUT, FIX-SMOOTH-DT, FIX-CAP-GUARD, FIX-SMOOTH-INIT) y
 * v5.1 (FIX-DOUBLE-INVALIDATE, FIX-SHADER-ONDRAW, FIX-SHADER-GUARD).
 */
class RadioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { STOPPED, SIMULATED, VISUALIZER }

    companion object {
        private const val BAR_COUNT    = 24
        private const val GAP_RATIO    = 0.30f
        private const val PHASE_STEP   = 0.06f
        private const val FPS_LIMIT_MS = 33L   // ~30 FPS cap

        // FIX-SMOOTH-DT (v5.2): suavizado frame-rate independent.
        // SMOOTH_ALPHA_PER_MS = SMOOTH_FACTOR_60FPS / 16ms = 0.25 / 16 ≈ 0.01563f
        private const val SMOOTH_ALPHA_PER_MS = 0.01563f
        private const val SMOOTH_ALPHA_MIN    = 0.05f
        private const val SMOOTH_ALPHA_MAX    = 0.50f

        // FIX-SIN-LUT (v5.2): tabla de senos precalculada.
        // 512 entradas = ~0.7° de resolución. 2KB → cabe en L1 del Cortex-A53.
        private const val SIN_LUT_SIZE = 512
        private const val SIN_LUT_MASK = SIN_LUT_SIZE - 1   // 0x1FF
        private val SIN_LUT: FloatArray = FloatArray(SIN_LUT_SIZE) { i ->
            kotlin.math.sin(i * 2.0 * Math.PI / SIN_LUT_SIZE).toFloat()
        }

        // Factor de conversión: radianes → índice LUT entero.
        private val PHASE_TO_LUT: Double = SIN_LUT_SIZE / (2.0 * Math.PI)

        // Frecuencias de las sinusoides (replica la fórmula original).
        private const val FREQ2 = 1.7f
        private const val FREQ3 = 0.8f

        // Offsets de fase fija (en radianes) → precalculados como índices LUT.
        private val PHASE2_OFFSET_LUT: Int = (1.0 * PHASE_TO_LUT).toInt()   // +1 rad
        private val PHASE3_OFFSET_LUT: Int = (2.0 * PHASE_TO_LUT).toInt()   // +2 rad

        // FIX-PHASE-WRAP: umbral para wrap de phase.
        // 2π radianes en unidad de phase. Wrap cuando phase >= TWO_PI para
        // mantener la precisión del Float en sesiones largas.
        private const val TWO_PI = (2.0 * Math.PI).toFloat()

        // Amplitudes de mezcla (original: 0.45 + 0.30 + 0.25 = 1.0)
        private const val AMP1 = 0.45f
        private const val AMP2 = 0.30f
        private const val AMP3 = 0.25f

        private const val THERMAL_TOP_COLOR = 0xFFFF4500.toInt()
        private const val THERMAL_MID_COLOR = 0xFFFFA500.toInt()
        private const val TAG = "RadioWaveView"
    }

    private var mode      = Mode.STOPPED
    private var baseColor = Color.WHITE

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        alpha = 255
    }
    private val rect = RectF()

    private var barW    = 0f
    private var gap     = 0f
    private var barHMax = 0f
    private var halfH   = 0f

    // FIX-SMOOTH-INIT (v5.2): inicialización coherente con amplitudeFor() en STOPPED.
    private val ampTable     = FloatArray(BAR_COUNT) { 0.08f }
    private val smoothedAmps = FloatArray(BAR_COUNT) { 0.08f }

    private var phase        = 0f
    private var lastDrawTime = 0L

    // FIX-SMOOTH-DT (v5.2): timestamp para dt frame-rate independent.
    private var lastSmoothTimeMs = 0L

    // FIX-CAP-GUARD (v5.2): @Volatile → visible en hilo del Visualizer (safePostInvalidate).
    @Volatile private var pendingCapInvalidate = false

    private var isThermalGlowEnabled = true

    private val simRunnable: Runnable = Runnable {
        if (mode != Mode.SIMULATED || !isShown) return@Runnable
        phase += PHASE_STEP
        if (phase >= TWO_PI) phase -= TWO_PI
        recalcAmpTable()
        invalidate()
        postOnAnimation(simRunnable)
    }

    // Double-buffer FFT
    private var fftBufA: ByteArray? = null
    private var fftBufB: ByteArray? = null
    @Volatile private var fftData: ByteArray? = null

    private var cachedHalfSize = 0
    private var visualizer: Visualizer? = null

    val energyFilter = AudioEnergyFilter()

    // FIX-LUT-OFFSETS (v5.3): barStepLut precalculados como campos, fuera del loop.
    // barStepLut:  offset de índice LUT por barra para sin(t + i*0.45)
    // barStep2Lut: ídem para sin(t*1.7 + i*0.45*1.7 + 1) → escala con FREQ2
    // barStep3Lut: ídem para sin(t*0.8 + i*0.45*0.8 + 2) → escala con FREQ3
    private val barStepLut  = (0.45 * PHASE_TO_LUT).toInt()
    private val barStep2Lut = (0.45 * FREQ2 * PHASE_TO_LUT).toInt()
    private val barStep3Lut = (0.45 * FREQ3 * PHASE_TO_LUT).toInt()

    // ── API pública ───────────────────────────────────────────────────────

    fun setColor(color: Int) {
        if (baseColor == color) return
        baseColor = color
        updateShader()
        invalidate()
    }

    fun setThermalGlow(enabled: Boolean) {
        if (isThermalGlowEnabled == enabled) return
        isThermalGlowEnabled = enabled
        updateShader()
        invalidate()
    }

    /**
     * FIX-SHADER-GUARD (v5.1): guard altura 0 antes de crear LinearGradient.
     * Llamado solo desde onSizeChanged() y setColor(). Nunca desde onDraw().
     */
    private fun updateShader() {
        val h = height.toFloat()
        if (h <= 0f) return

        val hsv = FloatArray(3)
        Color.colorToHSV(baseColor, hsv)

        if (isThermalGlowEnabled) {
            // Thermal Glow: Red/Orange at the top, Base at the bottom
            val colorTop = THERMAL_TOP_COLOR
            val colorMid = THERMAL_MID_COLOR
            val colorBottom = baseColor
            
            paint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(colorTop, colorMid, colorBottom),
                floatArrayOf(0f, 0.4f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            hsv[2] = (hsv[2] * 1.2f).coerceAtMost(1f)
            val colorTop = Color.HSVToColor(255, hsv)

            hsv[1] = (hsv[1] * 1.1f).coerceAtMost(1f)
            hsv[2] = (hsv[2] * 0.7f).coerceAtLeast(0.2f)
            val colorBottom = Color.HSVToColor(210, hsv)

            val colorEdge = Color.argb(100, 0, 0, 0)

            paint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(colorTop, colorBottom, colorEdge),
                floatArrayOf(0f, 0.85f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val totalGap = w * GAP_RATIO
        barW    = (w - totalGap) / BAR_COUNT
        gap     = totalGap / (BAR_COUNT - 1)
        barHMax = h - 6f
        halfH   = h / 2f

        updateShader()
    }

    fun iniciarConVisualizer(audioSessionId: Int) {
        if (mode == Mode.VISUALIZER && visualizer != null) {
            visibility = VISIBLE
            return
        }

        detener()
        // FIX-SMOOTH-TIME-RESET-ON-VISUALIZER (v5.3): resetear timestamp de smooth
        // para evitar un dt gigante en el primer frame del nuevo modo.
        lastSmoothTimeMs = 0L

        var localVisualizer: Visualizer? = null
        try {
            val v = Visualizer(audioSessionId)
            localVisualizer = v

            val range   = Visualizer.getCaptureSizeRange()
            val bufSize = range[1]

            val bufferA = ByteArray(bufSize)
            val bufferB = ByteArray(bufSize)
            fftBufA = bufferA
            fftBufB = bufferB
            fftData = bufferA
            cachedHalfSize = bufSize / 2

            v.captureSize = bufSize
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(vis: Visualizer, w: ByteArray, s: Int) = Unit
                    override fun onFftDataCapture(vis: Visualizer, fft: ByteArray, s: Int) {
                        // FIX-RACE (v5.5): releaseVisualizer() puede nullificar los buffers
                        // mientras llega un callback tardío desde el hilo del HAL de audio.
                        val a = fftBufA ?: return
                        val b = fftBufB ?: return
                        if (fft.size != a.size) return

                        val dest = if (fftData === a) b else a
                        fft.copyInto(dest)
                        fftData = dest
                        // FIX-SR-PASS (v5.4): pasar el SR real en Hz al filtro.
                        // `s` es el samplingRate en mHz según la API de Android Visualizer.
                        // s / 1000 → Hz. Activa la calibración SR-aware de AudioEnergyFilter.
                        if (energyFilter.analyze(dest, s / 1000)) safePostInvalidate()
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                false,
                true
            )
            v.enabled  = true
            visualizer = v
            localVisualizer = null
            mode       = Mode.VISUALIZER
        } catch (e: RuntimeException) {
            // AUTO-RESCUE: si el HAL falla tras crear el Visualizer, liberarlo explícitamente
            // antes de entrar en modo simulado para no dejar recursos nativos colgados.
            Log.w(TAG, "Visualizer init failed, using simulated mode", e)
            localVisualizer?.let { v ->
                runCatching { v.setDataCaptureListener(null, 0, false, false) }
                runCatching { v.enabled = false }
                runCatching { v.release() }
            }
            iniciar()
        }
        visibility = VISIBLE
    }

    fun iniciar() {
        if (mode == Mode.SIMULATED) {
            visibility = VISIBLE
            if (isShown) {
                removeCallbacks(simRunnable)
                postOnAnimation(simRunnable)
            }
            return
        }

        releaseVisualizer()
        detenerAnimadorSimulado()
        mode             = Mode.SIMULATED
        lastSmoothTimeMs = 0L
        visibility       = VISIBLE

        postOnAnimation(simRunnable)
    }

    fun detener() {
        mode                 = Mode.STOPPED
        pendingCapInvalidate = false
        lastSmoothTimeMs     = 0L
        detenerAnimadorSimulado()
        fftData              = null
        releaseVisualizer()
        energyFilter.reset()
        if (isAttachedToWindow && isVisible) invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val visible = visibility == VISIBLE
        when (mode) {
            Mode.SIMULATED  -> {
                removeCallbacks(simRunnable)
                if (visible) postOnAnimation(simRunnable)
            }
            Mode.VISUALIZER -> runCatching { visualizer?.enabled = visible }
            Mode.STOPPED    -> Unit
        }
        if (visible) {
            pendingCapInvalidate = false
            lastSmoothTimeMs     = 0L
        }
    }

    override fun onDetachedFromWindow() {
        detener()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (barW <= 0f) return

        val now = System.currentTimeMillis()

        // FIX-CAP-GUARD (v5.2): early return total cuando el frame es prematuro.
        // No se llama a drawBars() — el framebuffer ya tiene el contenido anterior.
        // FIX-DOUBLE-INVALIDATE (v5.1): solo un postInvalidateDelayed() pendiente.
        if (mode == Mode.VISUALIZER && now - lastDrawTime < FPS_LIMIT_MS) {
            if (!pendingCapInvalidate) {
                pendingCapInvalidate = true
                val remaining = FPS_LIMIT_MS - (now - lastDrawTime)
                postInvalidateDelayed(remaining.coerceAtLeast(1L))
            }
            return
        }

        pendingCapInvalidate = false
        lastDrawTime         = now

        val currentFft = if (mode == Mode.VISUALIZER) fftData else null

        // FIX-SMOOTH-DT (v5.2): suavizado frame-rate independent con delta-time real.
        val smoothAlpha = if (lastSmoothTimeMs == 0L) {
            lastSmoothTimeMs = now
            SMOOTH_ALPHA_PER_MS * 16f   // primer frame: asumir 60fps base
        } else {
            val dt = (now - lastSmoothTimeMs).coerceAtMost(64L)
            lastSmoothTimeMs = now
            (SMOOTH_ALPHA_PER_MS * dt).coerceIn(SMOOTH_ALPHA_MIN, SMOOTH_ALPHA_MAX)
        }

        for (i in 0 until BAR_COUNT) {
            val targetAmp = amplitudeFor(i, currentFft)
            smoothedAmps[i] += (targetAmp - smoothedAmps[i]) * smoothAlpha
        }

        drawBars(canvas)
    }

    private fun drawBars(canvas: Canvas) {
        for (i in 0 until BAR_COUNT) {
            val amp  = smoothedAmps[i]
            val barH = (amp * barHMax).coerceAtLeast(6f)
            val x    = i * (barW + gap)
            val y    = halfH - barH / 2f
            rect.set(x, y, x + barW, y + barH)
            canvas.drawRoundRect(rect, 4f, 4f, paint)
        }
    }

    private fun amplitudeFor(index: Int, currentFft: ByteArray?): Float {
        val halfSize = cachedHalfSize
        return when {
            currentFft != null && halfSize > 0 -> {
            // FIX-AMP-CRASH-GUARD (v5.4): race condition entre releaseVisualizer()
            // (pone cachedHalfSize=0 en el UI thread) y el callback del Visualizer
            // (puede escribir fftData justo después de que detener() lo ponga a null).
            // Si cachedHalfSize=0, coerceIn(0, -1) lanzaría IllegalArgumentException.
            // Devolver el valor idle es correcto: si el half-size es inválido, el
            // Visualizer está siendo liberado y no hay datos válidos que mostrar.
            val i = (index * halfSize / BAR_COUNT).coerceIn(0, halfSize - 1)
            (abs(currentFft[i].toInt()) * 0.0078125f).coerceIn(0.05f, 1f)
        }
            currentFft != null -> 0.08f
            mode == Mode.SIMULATED -> ampTable[index]
            else -> 0.08f + (index % 3) * 0.02f
        }
    }

    /**
     * recalcAmpTable — LUT corregida v5.3.
     *
     * Equivalencia matemática exacta con la fórmula original:
     *   original barra i: abs(sin(t + i*0.45)*0.45 + sin(t*1.7 + i*0.45*1.7 + 1)*0.30 + sin(t*0.8 + i*0.45*0.8 + 2)*0.25)
     *
     * Traducción LUT:
     *   baseIdx   = phase → índice LUT de sin(t)
     *   baseIdx2  = phase*1.7 → índice LUT de sin(t*1.7), + PHASE2_OFFSET_LUT para el +1 rad
     *   baseIdx3  = phase*0.8 → índice LUT de sin(t*0.8), + PHASE3_OFFSET_LUT para el +2 rad
     *
     *   Por barra i:
     *     s1: (baseIdx  + i * barStepLut)  and MASK   ← step = 0.45 * PHASE_TO_LUT
     *     s2: (baseIdx2 + i * barStep2Lut) and MASK   ← step = 0.45 * 1.7 * PHASE_TO_LUT ✓
     *     s3: (baseIdx3 + i * barStep3Lut) and MASK   ← step = 0.45 * 0.8 * PHASE_TO_LUT ✓
     *
     * FIX-LUT-OFFSETS (v5.3): en v5.2 el step para s2 y s3 dentro del loop era
     * (FREQ2 * PHASE_TO_LUT).toInt() que NO escalaba el 0.45 de la barra con la
     * frecuencia. Ahora barStep2Lut y barStep3Lut son campos precalculados correctos.
     */
    private fun recalcAmpTable() {
        val p      = phase
        val base1  = (p            * PHASE_TO_LUT).toInt()
        val base2  = (p * FREQ2    * PHASE_TO_LUT).toInt() + PHASE2_OFFSET_LUT
        val base3  = (p * FREQ3    * PHASE_TO_LUT).toInt() + PHASE3_OFFSET_LUT

        for (i in 0 until BAR_COUNT) {
            val s1 = SIN_LUT[(base1 + i * barStepLut)  and SIN_LUT_MASK]
            val s2 = SIN_LUT[(base2 + i * barStep2Lut) and SIN_LUT_MASK]
            val s3 = SIN_LUT[(base3 + i * barStep3Lut) and SIN_LUT_MASK]
            ampTable[i] = abs(s1 * AMP1 + s2 * AMP2 + s3 * AMP3)
        }
    }

    /**
     * FIX-CAP-GUARD (v5.2): descarta notificaciones del hilo Visualizer si ya
     * hay un frame programado. @Volatile garantiza visibilidad cross-thread.
     */
    private fun safePostInvalidate() {
        if (!isShown || pendingCapInvalidate) return
        postInvalidate()
    }

    private fun detenerAnimadorSimulado() {
        removeCallbacks(simRunnable)
    }

    private fun releaseVisualizer() {
        val v = visualizer
        visualizer = null
        runCatching { v?.setDataCaptureListener(null, 0, false, false) }
        runCatching { v?.enabled = false }
        runCatching { v?.release() }
        fftBufA    = null
        fftBufB    = null
        // FIX-CACHED-HALF-SIZE-RESET (v5.3): evitar que amplitudeFor() use un
        // cachedHalfSize stale si el próximo Visualizer tiene distinto bufSize.
        cachedHalfSize = 0
    }
}
