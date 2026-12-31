package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.View
import androidx.core.view.isVisible
import com.ruben.launcherruby.features.music.AudioEnergyFilter
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.common.AnimatorScaleMonitor
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * RadioWaveView v5.7 — Correct FFT + Continuous Frame Scheduling Edition
 * Optimizado para MediaTek AC8257 / PowerVR GE8300
 *
 * FIXES v5.6 sobre v5.5:
 *
 * FIX-BIN-AVERAGE (BUG-RWV-5):
 *   amplitudeFor() leía un único bin por barra:
 *     val i = (index * halfSize / BAR_COUNT).coerceIn(0, halfSize - 1)
 *     abs(currentFft[i]) * 0.0078125f
 *   Un bin único tiene alta varianza frame-a-frame, especialmente en el rango
 *   de frecuencias medias donde la densidad espectral es irregular en HUs chinas
 *   con HAL AC8257. Aunque el smoothing posterior reduce el efecto visual, la
 *   señal de entrada ruidosa hace que el smoothing necesite un alpha muy bajo
 *   (respuesta lenta) para ocultar el ruido, o un alpha alto con parpadeo.
 *   Fix: promediar un rango de bins de anchura binWidth = halfSize / BAR_COUNT.
 *   El coste adicional es O(binWidth) por barra por frame; en la práctica
 *   binWidth ≈ 1024/2/24 ≈ 21 bins → ~500 sumas de byte por frame, negliigible
 *   en el hilo de audio. El resultado es una amplitud más estable que permite
 *   usar un smoothAlpha más alto (respuesta más viva) sin parpadeo.
 *
 * FIX-CONTINUOUS-FRAMES (BUG-RWV-6):
 *   Si un callback FFT llegaba antes de expirar el límite de FPS, onDraw()
 *   descartaba ese frame sin garantizar otro dibujo al finalizar la ventana.
 *   Fix: programar un único frame pendiente para el instante elegible.
 *
 * FIX-COMPLEX-BIN-COUNT (BUG-RWV-7):
 *   cachedHalfSize ya representa el número de bins complejos del FFT. Volver a
 *   dividirlo por dos descartaba media banda útil. Ahora se aprovecha íntegramente el
 *   espectro disponible, omitiendo únicamente el bin DC.
 *
 * Mantenidas todas las correcciones de v5.5 (FIX-SR-PASS, FIX-AMP-CRASH-GUARD,
 * FIX-LINEAR-INTERPOLATOR-REUSE) y versiones anteriores.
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
        private const val DEFAULT_FRAME_INTERVAL_MS = com.ruben.launcherruby.core.thermal.ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
        private const val CAPTURE_PROBE_MS = 5_000L
        private const val BASE_FRAME_MS = 16.6667f

        // FIX-SMOOTH-DT (v5.2): suavizado frame-rate independent.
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

        // Frecuencias de las sinusoides.
        private const val FREQ2 = 1.7f
        private const val FREQ3 = 0.8f

        // Offsets de fase fija → precalculados como índices LUT.
        private val PHASE2_OFFSET_LUT: Int = (1.0 * PHASE_TO_LUT).toInt()   // +1 rad
        private val PHASE3_OFFSET_LUT: Int = (2.0 * PHASE_TO_LUT).toInt()   // +2 rad

        // FIX-PHASE-WRAP: umbral para wrap de phase.
        // 1.0, 1.7 and 0.8 all complete whole turns over 20π.
        private const val SIMULATED_PHASE_PERIOD = (20.0 * Math.PI).toFloat()

        internal fun advanceSimulatedPhase(phase: Float, elapsedMs: Long): Float =
            (phase + PHASE_STEP * (elapsedMs / BASE_FRAME_MS)) % SIMULATED_PHASE_PERIOD

        // Amplitudes de mezcla (0.45 + 0.30 + 0.25 = 1.0)
        private const val AMP1 = 0.45f
        private const val AMP2 = 0.30f
        private const val AMP3 = 0.25f

        private const val THERMAL_TOP_COLOR = 0xFFFF4500.toInt()
        private const val THERMAL_MID_COLOR = 0xFFFFA500.toInt()
        private val THERMAL_SHADER_POSITIONS = floatArrayOf(0f, 0.4f, 1f)
        private const val TAG = "RadioWaveView"
    }

    private var mode      = Mode.STOPPED
    private var baseColor = Color.WHITE

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        alpha = 255
    }
    private val rect = RectF()
    private val shaderColors = IntArray(3)

    private var barW    = 0f
    private var gap     = 0f
    private var stride  = 0f
    private var barHMax = 0f
    private var halfH   = 0f

    // FIX-SMOOTH-INIT (v5.2): inicialización coherente con amplitudeFor() en STOPPED.
    private val ampTable     = FloatArray(BAR_COUNT) { 0.08f }
    private val smoothedAmps = FloatArray(BAR_COUNT) { 0.08f }

    private var phase        = 0f
    @Volatile private var lastDrawTime = 0L
    private var lastSimFrameTime = 0L
    private var simulatedFrameScheduled = false
    @Volatile private var frameIntervalMs = DEFAULT_FRAME_INTERVAL_MS

    // FIX-SMOOTH-DT (v5.2): timestamp para dt frame-rate independent.
    private var lastSmoothTimeMs = 0L
    private var pendingVisualizerFrame = false
    private var animatorScaleChangeListener: ((Boolean) -> Unit)? = null
    private var animatorScaleObserverRegistered = false
    private val animatorScaleListener: (Boolean) -> Unit = { enabled ->
        if (isAttachedToWindow && animatorScaleObserverRegistered) {
            animatorScaleChangeListener?.invoke(enabled)
        }
    }
    private val visualizerFrameRunnable = Runnable {
        pendingVisualizerFrame = false
        if (mode == Mode.VISUALIZER && isRenderingVisible()) invalidate()
    }

    private var isThermalGlowEnabled = true
    private var thermalGlowAllowedByTemperature = true

    private val simRunnable: Runnable = Runnable {
        if (mode != Mode.SIMULATED || !isRenderingVisible()) {
            simulatedFrameScheduled = false
            return@Runnable
        }
        val now = SystemClock.uptimeMillis()
        val elapsed = if (lastSimFrameTime == 0L) frameIntervalMs else now - lastSimFrameTime
        val nextDelay = if (elapsed >= frameIntervalMs) {
            lastSimFrameTime = now
            val phaseElapsed = elapsed.coerceAtMost(100L)
            phase = advanceSimulatedPhase(phase, phaseElapsed)
            recalcAmpTable()
            invalidate()
            frameIntervalMs
        } else {
            (frameIntervalMs - elapsed).coerceAtLeast(1L)
        }
        postOnAnimationDelayed(simRunnable, nextDelay)
    }

    // Reuse the bar amplitudes from the most recent capture admitted by the audio filter.
    @Volatile private var expectedFftSize = 0
    private val fftAmpsA = FloatArray(BAR_COUNT)
    private val fftAmpsB = FloatArray(BAR_COUNT)
    @Volatile private var fftAmps: FloatArray? = null

    @Volatile private var cachedHalfSize = 0
    @Volatile private var visualizer: Visualizer? = null
    private var activeAudioSessionId = Int.MIN_VALUE
    @Volatile private var captureVisible = false
    private var failedVisualizerSessionId = Int.MIN_VALUE
    private val fftFrameCount = AtomicInteger()
    private val energyFrameCount = AtomicInteger()
    private val captureStopPending = AtomicBoolean()
    private val pendingAudioWake = AtomicBoolean()
    private val audioWakeRunnable = Runnable {
        pendingAudioWake.set(false)
        if (mode == Mode.VISUALIZER && captureVisible && isRenderingVisible()) invalidate()
    }
    private val captureStopRunnable = Runnable {
        captureStopPending.set(false)
        detener()
    }
    private val captureSummaryRunnable = Runnable {
        if (mode == Mode.VISUALIZER && isRenderingVisible() && CanBusDiagnosticLogger.isAcceptingEvents) {
            CanBusDiagnosticLogger.log(
                "RADIO_WAVE_FFT frames=" + fftFrameCount.get() +
                    " energyFrames=" + energyFrameCount.get()
            )
        }
    }

    private val energyFilter = AudioEnergyFilter()

    // FIX-LUT-OFFSETS (v5.3): barStepLut precalculados como campos, fuera del loop.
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

    fun setFrameIntervalMs(intervalMs: Long) {
        require(intervalMs > 0L) { "intervalMs must be positive" }
        val coerced = intervalMs.coerceAtLeast(DEFAULT_FRAME_INTERVAL_MS)
        if (frameIntervalMs == coerced) return
        frameIntervalMs = coerced
        lastDrawTime = 0L
        cancelPendingVisualizerFrame()
        if (mode == Mode.SIMULATED && isRenderingVisible()) {
            detenerAnimadorSimulado()
            scheduleSimulatedFrame()
        } else if (mode == Mode.VISUALIZER && isRenderingVisible()) {
            invalidate()
        }
    }

    fun setThermalGlow(enabled: Boolean) {
        if (isThermalGlowEnabled == enabled) return
        val wasVisible = isThermalGlowEnabled && thermalGlowAllowedByTemperature
        isThermalGlowEnabled = enabled
        if (wasVisible != (isThermalGlowEnabled && thermalGlowAllowedByTemperature)) {
            updateShader()
            invalidate()
        }
    }

    internal fun setThermalGlowAllowedByTemperature(allowed: Boolean) {
        if (thermalGlowAllowedByTemperature == allowed) return
        val wasVisible = isThermalGlowEnabled && thermalGlowAllowedByTemperature
        thermalGlowAllowedByTemperature = allowed
        if (wasVisible != (isThermalGlowEnabled && thermalGlowAllowedByTemperature)) {
            updateShader()
            invalidate()
        }
    }

    /** The owner re-evaluates wave eligibility when Android's animator scale changes. */
    internal fun setAnimatorScaleChangeListener(listener: ((Boolean) -> Unit)?) {
        if (animatorScaleChangeListener === listener) return
        animatorScaleChangeListener = listener
        if (listener == null) {
            unregisterAnimatorScaleObserver()
        }
        else if (isAttachedToWindow) registerAnimatorScaleObserver()
    }

    /**
     * FIX-SHADER-GUARD (v5.1): guard altura 0 antes de crear LinearGradient.
     * Llamado solo desde onSizeChanged() y setColor(). Nunca desde onDraw().
     */
    private fun updateShader() {
        val h = height.toFloat()
        if (h <= 0f) return

        if (isThermalGlowEnabled && thermalGlowAllowedByTemperature) {
            shaderColors[0] = THERMAL_TOP_COLOR
            shaderColors[1] = THERMAL_MID_COLOR
            shaderColors[2] = baseColor
            paint.shader = LinearGradient(0f, 0f, 0f, h, shaderColors, THERMAL_SHADER_POSITIONS, Shader.TileMode.CLAMP)
            paint.alpha = 255
        } else {
            paint.shader = null
            paint.color = baseColor
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) {
            barW = 0f
            if (oldw > 0 && oldh > 0) syncRenderingVisibility()
            return
        }

        val totalGap = w * GAP_RATIO
        barW    = (w - totalGap) / BAR_COUNT
        gap     = totalGap / (BAR_COUNT - 1)
        stride  = barW + gap
        barHMax = h - 6f
        halfH   = h / 2f

        updateShader()
        if (oldw <= 0 || oldh <= 0) syncRenderingVisibility()
    }

    fun iniciarConVisualizer(audioSessionId: Int) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled() || !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake) { detener(); return }
        if (failedVisualizerSessionId == audioSessionId) return
        if (mode == Mode.VISUALIZER && visualizer != null && activeAudioSessionId == audioSessionId) {
            visibility = VISIBLE
            syncRenderingVisibility()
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
            expectedFftSize = bufSize
            cachedHalfSize = bufSize / 2

            check(v.setCaptureSize(bufSize) == Visualizer.SUCCESS) {
                "Visualizer capture size rejected"
            }
            val listenerStatus = v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(vis: Visualizer, w: ByteArray, s: Int) = Unit
                    override fun onFftDataCapture(vis: Visualizer, fft: ByteArray, s: Int) {
                        if (visualizer !== vis) return
                        if (!android.animation.ValueAnimator.areAnimatorsEnabled() ||
                            !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake) {
                            if (captureStopPending.compareAndSet(false, true) && !post(captureStopRunnable)) {
                                captureStopPending.set(false)
                            }
                            return
                        }
                        val size = expectedFftSize
                        if (size == 0 || fft.size != size) return
                        fftFrameCount.incrementAndGet()
                        if (!energyFilter.analyze(fft, s / 1000)) return
                        energyFrameCount.incrementAndGet()
                        if (!captureVisible) return
                        val destAmps = if (fftAmps === fftAmpsA) fftAmpsB else fftAmpsA
                        fftAmps = if (computeBarAmplitudes(fft, cachedHalfSize, destAmps)) destAmps else null
                        if (pendingAudioWake.compareAndSet(false, true)) {
                            val elapsed = SystemClock.uptimeMillis() - lastDrawTime
                            val delay = (frameIntervalMs - elapsed).coerceAtLeast(0L)
                            if (!postDelayed(audioWakeRunnable, delay)) {
                                pendingAudioWake.set(false)
                            } else if (!captureVisible || visualizer !== vis) {
                                removeCallbacks(audioWakeRunnable)
                                pendingAudioWake.set(false)
                            }
                        }
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                false,
                true
            )
            check(listenerStatus == Visualizer.SUCCESS) {
                "Visualizer FFT listener rejected: $listenerStatus"
            }
            visualizer = v
            activeAudioSessionId = audioSessionId
            localVisualizer = null
            mode       = Mode.VISUALIZER
        } catch (e: RuntimeException) {
            Log.w(TAG, "Visualizer init failed, using simulated mode", e)
            CanBusDiagnosticLogger.log("RADIO_WAVE_CAPTURE fallback=init error=" + e.javaClass.simpleName)
            localVisualizer?.let { v ->
                runCatching { v.setDataCaptureListener(null, 0, false, false) }
                runCatching { v.enabled = false }
                runCatching { v.release() }
            }
            iniciar()
            failedVisualizerSessionId = audioSessionId
        }
        visibility = VISIBLE
        syncRenderingVisibility()
    }

    fun iniciar() {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled() || !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake) { detener(); return }
        failedVisualizerSessionId = Int.MIN_VALUE
        if (mode == Mode.SIMULATED) {
            visibility = VISIBLE
            syncRenderingVisibility()
            return
        }

        releaseVisualizer()
        detenerAnimadorSimulado()
        mode             = Mode.SIMULATED
        lastSmoothTimeMs = 0L
        visibility       = VISIBLE

        syncRenderingVisibility()
    }

    fun detener() {
        captureVisible = false
        removeCallbacks(captureStopRunnable)
        captureStopPending.set(false)
        failedVisualizerSessionId = Int.MIN_VALUE
        removeCallbacks(captureSummaryRunnable)
        mode             = Mode.STOPPED
        lastSmoothTimeMs = 0L
        lastSimFrameTime = 0L
        detenerAnimadorSimulado()
        cancelPendingVisualizerFrame()
        fftAmps          = null
        releaseVisualizer()
        energyFilter.reset()
        if (isAttachedToWindow && isVisible) invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerAnimatorScaleObserver()
        syncRenderingVisibility()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncRenderingVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncRenderingVisibility()
    }

    private fun syncRenderingVisibility() {
        val visible = isRenderingVisible()
        captureVisible = visible
        when (mode) {
            Mode.SIMULATED  -> {
                if (!visible) {
                    detenerAnimadorSimulado()
                } else if (!simulatedFrameScheduled) {
                    lastSmoothTimeMs = 0L
                    scheduleSimulatedFrame()
                }
            }
            Mode.VISUALIZER -> {
                val captureError = runCatching {
                    visualizer?.let {
                        if (it.enabled != visible) {
                            if (visible) {
                                fftFrameCount.set(0)
                                energyFrameCount.set(0)
                            }
                            check(it.setEnabled(visible) == Visualizer.SUCCESS) {
                                "Visualizer enable rejected"
                            }
                            if (visible) {
                                CanBusDiagnosticLogger.log("RADIO_WAVE_CAPTURE enabled session=output_mix")
                                removeCallbacks(captureSummaryRunnable)
                                postDelayed(captureSummaryRunnable, CAPTURE_PROBE_MS)
                            }
                        }
                    }
                }.exceptionOrNull()
                if (captureError != null) {
                    Log.w(TAG, "Visualizer visibility update failed, using simulated mode", captureError)
                    CanBusDiagnosticLogger.log("RADIO_WAVE_CAPTURE fallback=enable error=" + captureError.javaClass.simpleName)
                    val failedSessionId = activeAudioSessionId
                    iniciar()
                    failedVisualizerSessionId = failedSessionId
                    return
                }
                if (!visible) {
                    removeCallbacks(captureSummaryRunnable)
                    cancelPendingVisualizerFrame()
                } else {
                    lastSmoothTimeMs = 0L
                }
            }
            Mode.STOPPED    -> Unit
        }
    }

    override fun onDetachedFromWindow() {
        detener()
        unregisterAnimatorScaleObserver()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (barW <= 0f) return

        val now = SystemClock.uptimeMillis()

        if (mode == Mode.VISUALIZER && now - lastDrawTime < frameIntervalMs) {
            scheduleNextVisualizerFrame(now)
            drawBars(canvas) // CRITICAL FIX: Draw current state even if skipping FFT update!
            return
        }

        cancelPendingVisualizerFrame()
        lastDrawTime = now

        val currentAmps = if (mode == Mode.VISUALIZER) fftAmps else null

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
            val targetAmp = when {
                currentAmps != null -> currentAmps[i]
                mode == Mode.SIMULATED -> ampTable[i]
                else -> 0.08f + (i % 3) * 0.02f
            }
            smoothedAmps[i] += (targetAmp - smoothedAmps[i]) * smoothAlpha
        }

        drawBars(canvas)
    }

    private fun drawBars(canvas: Canvas) {
        var x = 0f
        for (i in 0 until BAR_COUNT) {
            val amp  = smoothedAmps[i]
            val barH = (amp * barHMax).coerceAtLeast(6f)
            val y    = halfH - barH / 2f
            rect.set(x, y, x + barW, y + barH)
            canvas.drawRoundRect(rect, 4f, 4f, paint)
            x += stride
        }
    }

    private fun computeBarAmplitudes(currentFft: ByteArray, halfSize: Int, out: FloatArray): Boolean {
        // Android Visualizer entrega FFT en pares real/imaginario; se omite el bin DC.
        val complexBins = minOf(halfSize, currentFft.size / 2)
        if (complexBins <= 1) return false
        val usableBins = complexBins - 1
        for (index in 0 until BAR_COUNT) {
            val binStart = 1 + index * usableBins / BAR_COUNT
            val binEnd = (1 + (index + 1) * usableBins / BAR_COUNT).coerceAtMost(complexBins)
            var sum = 0f
            for (bin in binStart until binEnd) {
                val base = bin * 2
                val real = currentFft[base].toInt()
                val imaginary = currentFft[base + 1].toInt()
                val ar = if (real < 0) -real else real
                val ai = if (imaginary < 0) -imaginary else imaginary
                sum += if (ar > ai) ar + (ai * 0.4f) else ai + (ar * 0.4f)
            }
            val avg = sum / (binEnd - binStart).coerceAtLeast(1)
            out[index] = (avg / 128f).coerceIn(0.05f, 1f)
        }
        return true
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

    private fun isRenderingVisible(): Boolean =
        android.animation.ValueAnimator.areAnimatorsEnabled() &&
            com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake &&
            width > 0 && height > 0 && isAttachedToWindow && windowVisibility == VISIBLE && isShown

    private fun registerAnimatorScaleObserver() {
        if (animatorScaleObserverRegistered || animatorScaleChangeListener == null) return
        AnimatorScaleMonitor.addListener(context, animatorScaleListener)
        animatorScaleObserverRegistered = true
    }

    private fun unregisterAnimatorScaleObserver() {
        if (!animatorScaleObserverRegistered) return
        AnimatorScaleMonitor.removeListener(animatorScaleListener)
        animatorScaleObserverRegistered = false
    }

    private fun scheduleNextVisualizerFrame(now: Long) {
        if (pendingVisualizerFrame) return
        pendingVisualizerFrame = true
        postDelayed(
            visualizerFrameRunnable,
            (frameIntervalMs - (now - lastDrawTime)).coerceAtLeast(1L)
        )
    }

    private fun cancelPendingVisualizerFrame() {
        removeCallbacks(audioWakeRunnable)
        pendingAudioWake.set(false)
        if (!pendingVisualizerFrame) return
        removeCallbacks(visualizerFrameRunnable)
        pendingVisualizerFrame = false
    }

    private fun scheduleSimulatedFrame() {
        lastSimFrameTime = 0L
        simulatedFrameScheduled = true
        postOnAnimation(simRunnable)
    }

    private fun detenerAnimadorSimulado() {
        if (simulatedFrameScheduled) {
            simulatedFrameScheduled = false
            removeCallbacks(simRunnable)
        }
    }

    private fun releaseVisualizer() {
        val v = visualizer
        visualizer = null
        activeAudioSessionId = Int.MIN_VALUE
        runCatching { v?.setDataCaptureListener(null, 0, false, false) }
        runCatching { v?.enabled = false }
        runCatching { v?.release() }
        expectedFftSize = 0
        fftAmps         = null
        cancelPendingVisualizerFrame()
        // FIX-CACHED-HALF-SIZE-RESET (v5.3): evitar cachedHalfSize stale.
        cachedHalfSize = 0
    }
}
