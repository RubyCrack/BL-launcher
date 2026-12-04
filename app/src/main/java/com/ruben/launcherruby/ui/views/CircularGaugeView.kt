package com.ruben.launcherruby.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.ui.common.UiTypography
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * CircularGaugeView v12.3 — No-Shader-OnDraw + NeedlePath-Fix Edition
 *
 * Correcciones v12.2 sobre v12.1:
 *
 *  FIX-P  (BUG-CGV-1) calibrationAnimator.cancel() dispara onAnimationEnd()
 *         además de onAnimationCancel() en Android (comportamiento documentado
 *         de AnimatorListenerAdapter). En onDetachedFromWindow() la secuencia
 *         es cancel() → onAnimationEnd() → invalidate(). Llamar invalidate()
 *         sobre una vista sin ventana es inofensivo para el sistema pero genera
 *         trabajo inútil y puede retrasar el GC del render thread en el AC8257
 *         (que ya está bajo presión de memoria).
 *         Fix: guard `if (!isAttachedToWindow) return` al inicio de
 *         onAnimationEnd(), antes de cualquier otra operación.
 *
 *         Análisis de efecto secundario: si la vista se desacopla durante la
 *         calibración y luego se re-acopla, onAttachedToWindow() lanza un nuevo
 *         postDelayed(calibrationStartRunnable, 600). isCalibrating quedará en
 *         false (seteado por onDetachedFromWindow) y lastFrameTimeNs en 0L
 *         (seteado por la rama de guard). La próxima calibración arrancará
 *         correctamente desde el nuevo onAttachedToWindow. Sin regresión.
 *
 *  FIX-Q  (BUG-CGV-2) División por cero en onDraw() cuando maxValue == minValue.
 *         Si configure() se llama con min == max (caso de error o gauge sin
 *         rango definido), la expresión:
 *           `(needleValue - minValue) / (maxValue - minValue)`
 *         produce NaN. drawArc() con NaN como sweepAngle tiene comportamiento
 *         indefinido en la PowerVR GE8300 y puede crashar el render thread.
 *         Aunque configure() está bajo control del desarrollador, un error de
 *         datos CAN podría producir maxValue == minValue si el rango se calcula
 *         dinámicamente.
 *         Fix: calcular `range = maxValue - minValue` y hacer guard antes de la
 *         división. Si range <= 0f, sweepAngle = 0f. Coste: una resta y una
 *         comparación Float por frame de render — negligible.
 *
 *         Análisis de efecto secundario: sweepAngle = 0f con range inválido
 *         muestra la aguja en la posición inicial (135°) y ningún arco de
 *         relleno. Es el comportamiento visible correcto ante un gauge sin
 *         rango definido. No se afectan los paths normales donde range > 0.
 *
 * Mantenidas todas las correcciones de v12.1 (FIX-M..O) y v12.0 (FIX-I..L)
 * y v11.0 (FIX-A..H).
 */
class CircularGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var minValue = 0f
    private var maxValue = 100f
    private var label    = ""
    private var unit     = ""
    private var accentColor      = Color.CYAN
    private var configuredAccentColor = Color.CYAN
    private var presentationAccentColor: Int? = null
    private var accentColorAlpha = 0
    private var valueColor = Color.WHITE
    private var lightSurface = false

    var isMetalGlowEnabled = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // FIX-M (v12.1): flag para distinguir "nunca configurado" de "configurado con el mismo color".
    // Garantiza que paintFillAlpha.color se inicialice siempre en el primer configure().
    private var accentColorInitialized = false

    // FIX-N (v12.1): flag para saber si configure() fue llamado antes de la calibración automática.
    private var configureWasCalled = false

    private var targetValue  = 0f
    private var needleValue  = 0f
    private var isCalibrating = false
    // Sin dato (NaN): la aguja descansa en el mínimo y el valor se pinta como "--" en vez de
    // mostrar el mínimo de la escala como si fuera una lectura real.
    private var isUnknown = false

    // FIX-C (v11): timestamp del último frame para lerp frame-rate independent.
    private var motionActive = true
    private var motionVisible = false
    private var calibrationStarted = false
    private var lastFrameTimeNs = 0L
    private var frameIntervalMs: Long? = ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
    private val frameScheduler = ViewFrameScheduler(this, frameIntervalMs) {
        canRender()
    }

    // ── PINTURAS INMUTABLES ────────────────────────────────────────────────
    //
    // REGLA: ninguna de estas Paints se muta en onDraw().
    // Toda configuración ocurre en init{} o onSizeChanged() o applyAccentColor().

    // Arco de fondo — color fijo, asignado en init.
    private val paintTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style      = Paint.Style.STROKE
        strokeCap  = Paint.Cap.ROUND
        color      = 0x19FFFFFF
    }

    // Arco alpha ancho — color actualizado en applyAccentColor(), nunca en onDraw().
    private val paintFillAlpha = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style     = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        // color inicializado en applyAccentColor() desde configure() (FIX-M v12.1)
    }

    // Arco brillante estrecho — shader lazy, strokeWidth en onSizeChanged().
    private val paintFillShader = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style     = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val paintNeedleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val paintNeedleGlowOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val paintNeedleGlowMid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val paintNeedleEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = 0xAA000000.toInt()
        strokeJoin = Paint.Join.ROUND
    }
    private val paintNeedleHub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val paintValue = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color     = Color.WHITE
        typeface  = UiTypography.condensedBold
    }
    private val paintLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface  = UiTypography.condensedBold
    }
    private val paintUnit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color     = Color.GRAY
        typeface  = UiTypography.condensedNormal
    }

    // ── GRÁFICOS Y SHADERS PRECACHEADOS ──────────────────────────────────
    private val needlePath      = Path()
    private val rectF           = RectF()

    private var centerX = 0f
    private var centerY = 0f
    private var radius  = 0f

    private var sweepGradient: SweepGradient? = null
    private val shaderMatrix    = Matrix()
    private val shaderColors    = IntArray(4)
    private val shaderPositions = floatArrayOf(0f, 0.35f, 0.65f, 1f)

    // ── MOTOR DE TEXTO ZERO-ALLOCATION ───────────────────────────────────
    private val valueBuffer    = CharArray(8)
    private var valueBufferStart = 0
    private var valueCharCount   = 0
    private var lastValueInt     = Int.MIN_VALUE

    companion object {
        private const val UNKNOWN_VALUE_TEXT = "--"

        // Lerp ease-out frame-rate independent. Sin Math.pow(), sin JNI.
        // alpha = LERP_BASE_ALPHA * (dt_ms / 16f). A 60fps α≈0.22, a 30fps α≈0.44.
        private const val LERP_BASE_ALPHA = 0.22f
        private const val LERP_MIN_ALPHA  = 0.05f
        private const val LERP_MAX_ALPHA  = 0.65f

        private const val NEEDLE_SNAP_FRACTION = 0.002f
        private const val NEEDLE_SNAP_MIN      = 0.002f
        private const val NEEDLE_GLOW_OUTER_ALPHA = 38
        private const val NEEDLE_GLOW_MID_ALPHA = 102
        private const val DARK_TRACK_COLOR = 0x19FFFFFF
        private const val LIGHT_TRACK_COLOR = 0x26000000
        private const val LIGHT_UNIT_COLOR = 0xFF58636E.toInt()
        private const val LIGHT_NEEDLE_COLOR = 0xFF27313A.toInt()
        private const val LIGHT_NEUTRAL_VALUE_COLOR = 0xFF404A55.toInt()
        private const val NEUTRAL_CHANNEL_SPREAD = 8
        private const val NEUTRAL_VALUE_MIN_CHANNEL = 160
    }

    // ── ANIMADORES ───────────────────────────────────────────────────────
    private val calibrationInterpolator = UiMotionInterpolators.automotive

    private val calibrationAnimator: ValueAnimator =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration     = 1800
            interpolator = calibrationInterpolator
            addUpdateListener {
                if (!canAnimate()) { syncMotionVisibility(); return@addUpdateListener }
                val f = it.animatedFraction
                needleValue = minValue + (maxValue - minValue) * (if (f <= 0.5f) f * 2f else (1f - f) * 2f)
                frameScheduler.request()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // FIX-P (v12.2): cancel() en onDetachedFromWindow() dispara también
                    // onAnimationEnd(). Si la vista no está adjunta, invalidate() es
                    // trabajo inútil que presiona el GC y el render thread del AC8257.
                    // Guard: si no hay ventana, solo limpiar el estado sin redibujar.
                    if (!isAttachedToWindow) {
                        isCalibrating   = false
                        lastFrameTimeNs = 0L
                        return
                    }
                    isCalibrating   = false
                    lastFrameTimeNs = 0L
                    frameScheduler.request()
                }
            })
        }

    private val calibrationStartRunnable = Runnable { runCalibration() }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────


    fun setMotionActive(active: Boolean) {
        motionActive = active
        syncMotionVisibility()
        if (active && !motionVisible) frameScheduler.request()
    }

    fun setThermalLevel(level: ThermalLevel) {
        val interval = ThermalRenderBudget.intervalMs(level)
        if (frameIntervalMs == interval) return
        frameIntervalMs = interval
        syncMotionVisibility()
        frameScheduler.updateInterval(interval)
        if (interval == null) frameScheduler.request()
    }

    private fun canRender(): Boolean =
        motionActive && isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun canAnimate(): Boolean = canRender() && frameIntervalMs != null && ValueAnimator.areAnimatorsEnabled()

    private fun syncMotionVisibility() {
        val visible = canAnimate()
        if (!canRender()) frameScheduler.cancel()
        if (visible == motionVisible) return
        stopMotion()
        motionVisible = visible
        needleValue = targetValue
        lastFrameTimeNs = 0L
        if (visible) {
            frameScheduler.request()
            if (!calibrationStarted) postDelayed(calibrationStartRunnable, 600)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncMotionVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncMotionVisibility()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) syncMotionVisibility()
    }

    internal fun stopMotion() {
        motionVisible = false
        removeCallbacks(calibrationStartRunnable)
        calibrationAnimator.cancel()
        frameScheduler.cancel()
        // FIX-K (v12.0): resetear isCalibrating para que updateValue() pueda invalidar
        // correctamente al re-attach antes de que arranque la siguiente calibración.
        isCalibrating = false
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Inicialización estática del gauge. Llamar desde Activity/Fragment en onCreate.
     * No llamar desde el hot-path CAN.
     */
    fun configure(min: Float, max: Float, label: String, unit: String, color: Int) {
        this.minValue = min
        this.maxValue = max
        this.label    = label
        this.unit     = unit
        configuredAccentColor = color
        updateLabelTextSize()
        // FIX-M (v12.1): pasar siempre por applyAccentColor la primera vez,
        // independientemente de si color == accentColor (valor por defecto CYAN).
        applyAccentColor(presentationAccentColor ?: color, forceInit = !accentColorInitialized)
        accentColorInitialized = true
        configureWasCalled     = true   // FIX-N (v12.1)
        lastValueInt           = Int.MIN_VALUE
        frameScheduler.request()
    }

    /**
     * Hot-path CAN: solo recibe el valor, sin reconfiguración.
     * Preserve fractional telemetry; the frame scheduler coalesces redraws.
     */
    fun updateValue(value: Float) {
        if (!value.isFinite()) {
            // Sin dato: aguja al mínimo y "--". Solo invalida en la transición a desconocido.
            if (!isUnknown) {
                isUnknown = true
                lastValueInt = Int.MIN_VALUE
                targetValue = minValue
                if (!canAnimate()) { syncMotionVisibility(); needleValue = targetValue }
                if (!isCalibrating) frameScheduler.request()
            }
            return
        }
        val wasUnknown = isUnknown
        isUnknown = false
        // Keep the reading intact; onDraw limits only the dial geometry.
        val targetChanged = value != targetValue
        if (!wasUnknown && !targetChanged) return
        if (targetChanged) targetValue = value
        if (!canAnimate()) { syncMotionVisibility(); needleValue = targetValue }
        if (!isCalibrating) frameScheduler.request()
    }

    /** Compatibilidad con código existente. */
    /**
     * Color SOLO del texto del valor numérico (no del arco/acento). Lo usa el
     * dashboard performance para señalar zonas frío/normal/precaución/peligro
     * según el valor. El valor se dibuja de forma dinámica (fuera de la capa
     * estática), así que basta con invalidar; no hay que reconstruir nada.
     */
    fun setValueColor(color: Int) {
        if (valueColor == color) return
        valueColor = color
        applyValueColor()
        frameScheduler.request()
    }

    /** Changes gauge decoration for the selected dashboard surface, outside telemetry updates. */
    fun setPresentationAccentColor(color: Int?) {
        if (presentationAccentColor == color) return
        presentationAccentColor = color
        applyAccentColor(color ?: configuredAccentColor)
        frameScheduler.request()
    }

    /** Keeps neutral gauge details legible on a light Minimal dashboard without recoloring alerts. */
    fun setLightSurface(light: Boolean) {
        if (lightSurface == light) return
        lightSurface = light
        paintTrack.color = if (light) LIGHT_TRACK_COLOR else DARK_TRACK_COLOR
        paintUnit.color = if (light) LIGHT_UNIT_COLOR else Color.GRAY
        paintNeedleHub.color = if (light) LIGHT_NEEDLE_COLOR else Color.WHITE
        applyValueColor()
        rebuildNeedleFillColor()
        frameScheduler.request()
    }

    fun setData(value: Float, min: Float, max: Float, label: String, unit: String, color: Int) {
        if (this.minValue != min || this.maxValue != max ||
            this.label != label || this.unit != unit || configuredAccentColor != color) {
            configure(min, max, label, unit, color)
        }
        updateValue(value)
    }

    private fun applyValueColor() {
        paintValue.color = if (lightSurface && isNeutralValueColor(valueColor)) {
            LIGHT_NEUTRAL_VALUE_COLOR
        } else {
            valueColor
        }
    }

    private fun isNeutralValueColor(color: Int): Boolean {
        val red = color ushr 16 and 0xFF
        val green = color ushr 8 and 0xFF
        val blue = color and 0xFF
        return maxOf(red, green, blue) - minOf(red, green, blue) <= NEUTRAL_CHANNEL_SPREAD &&
            red >= NEUTRAL_VALUE_MIN_CHANNEL
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers internos
    // ─────────────────────────────────────────────────────────────────────

    /**
     * FIX-M (v12.1): forceInit = true omite el guard de igualdad de color para
     * garantizar la inicialización de paintFillAlpha en el primer configure(),
     * incluso si el color pasado coincide con el valor por defecto del campo accentColor.
     */
    private fun applyAccentColor(color: Int, forceInit: Boolean = false) {
        if (!forceInit && this.accentColor == color) return
        this.accentColor      = color
        lastValueInt          = Int.MIN_VALUE
        this.accentColorAlpha = (70 shl 24) or (color and 0x00FFFFFF)
        // FIX-I (v12.0): asignación a paintFillAlpha aquí, nunca en onDraw().
        paintFillAlpha.color  = this.accentColorAlpha
        paintLabel.color      = color
        paintNeedleGlowOuter.color = withAlpha(color, NEEDLE_GLOW_OUTER_ALPHA)
        paintNeedleGlowMid.color = withAlpha(color, NEEDLE_GLOW_MID_ALPHA)
        rebuildSweepGradient()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha shl 24) or (color and 0x00FFFFFF)

    private fun updateLabelTextSize() {
        if (radius <= 0f) return
        paintLabel.textSize = when {
            label.length >= 7 -> radius * 0.28f
            label.length >= 6 -> radius * 0.31f
            else              -> radius * 0.36f
        }
    }

    /**
     * FIX-N (v12.1): guard de calibración.
     * Si configure() no fue llamado aún, el rango min/max es el por defecto (0..100)
     * que puede ser incorrecto para este gauge. Se omite la calibración automática
     * y se pospone hasta que configure() la solicite explícitamente.
     */
    private fun runCalibration() {
        if (!configureWasCalled || !canAnimate() || calibrationStarted) return
        calibrationStarted = true
        isCalibrating   = true
        lastFrameTimeNs = 0L
        calibrationAnimator.cancel()
        calibrationAnimator.start()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Layout
    // ─────────────────────────────────────────────────────────────────────

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        centerX = w / 2f
        centerY = h / 2f
        radius  = (minOf(w, h) / 2f) * 0.70f

        val strokeW = radius * 0.28f
        paintTrack.strokeWidth      = strokeW
        // FIX-I (v12.0): strokeWidths calculados aquí, nunca en onDraw().
        paintFillAlpha.strokeWidth  = strokeW
        paintFillShader.strokeWidth = strokeW * 0.45f
        paintNeedleGlowOuter.strokeWidth = radius * 0.16f
        paintNeedleGlowMid.strokeWidth = radius * 0.09f

        rectF.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius)

        paintValue.textSize = radius * 0.85f
        paintUnit.textSize  = radius * 0.22f
        updateLabelTextSize()

        val bW = radius * 0.16f
        needlePath.reset()
        needlePath.moveTo(radius * -0.10f, -bW * 0.36f)
        needlePath.lineTo(radius * 0.10f,  bW * 0.36f)
        needlePath.lineTo(radius * 1.10f, 0f)
        needlePath.close()

        rebuildSweepGradient()
    }

    /**
     * FIX-R (v12.3): el SweepGradient se crea fuera de onDraw().
     * Se reconstruye solo cuando cambia la geometría o el accentColor.
     */
    private fun rebuildSweepGradient() {
        if (radius <= 0f) {
            sweepGradient = null
            paintFillShader.shader = null
            return
        }

        shaderColors[0] = Color.TRANSPARENT
        shaderColors[1] = accentColor
        shaderColors[2] = accentColor
        shaderColors[3] = Color.TRANSPARENT
        shaderMatrix.setRotate(135f, centerX, centerY)
        sweepGradient = SweepGradient(centerX, centerY, shaderColors, shaderPositions).apply {
            setLocalMatrix(shaderMatrix)
        }
        paintFillShader.shader = sweepGradient

        paintNeedleFill.shader = null
        rebuildNeedleFillColor()
    }

    private fun rebuildNeedleFillColor() {
        paintNeedleFill.color = if (lightSurface) LIGHT_NEEDLE_COLOR else Color.WHITE
    }

    // ─────────────────────────────────────────────────────────────────────
    // formatValueToBuffer — zero-allocation, sin arraycopy (FIX-D v11)
    // ─────────────────────────────────────────────────────────────────────

    private fun formatValueToBuffer(value: Float) {
        if (!value.isFinite()) return
        val total = (value * 10f).roundToInt().coerceIn(-999_999, 9_999_999)
        if (total == lastValueInt) return
        lastValueInt = total

        var v   = if (total < 0) -total else total
        var pos = 7

        valueBuffer[pos--] = (48 + (v % 10)).toChar()
        valueBuffer[pos--] = '.'
        v /= 10

        if (v == 0) {
            valueBuffer[pos--] = '0'
        } else {
            while (v > 0 && pos >= 0) {
                valueBuffer[pos--] = (48 + (v % 10)).toChar()
                v /= 10
            }
        }

        if (total < 0 && pos >= 0) valueBuffer[pos--] = '-'

        valueBufferStart = pos + 1
        valueCharCount   = 8 - valueBufferStart
    }

    // ─────────────────────────────────────────────────────────────────────
    // Render — CERO mutaciones de Paint aquí
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        // ── Lerp de aguja frame-rate independent ──────────────────────────
        //
        // Lerp ease-out escalado con dt, sin Math.pow() ni JNI.
        // La aguja comparte el límite de frames con las entradas CAN y la calibración.
        // En reposo no se programa ningún redibujado.
        if (!canAnimate()) {
            needleValue = targetValue
            lastFrameTimeNs = 0L
        } else if (!isCalibrating) {
            val now   = android.os.SystemClock.elapsedRealtimeNanos()
            val dtNs  = if (lastFrameTimeNs == 0L) 16_000_000L
            else (now - lastFrameTimeNs).coerceAtMost(64_000_000L)
            lastFrameTimeNs = now

            val diff = targetValue - needleValue
            val range = maxValue - minValue
            val snapThreshold = if (range > 0f) range * NEEDLE_SNAP_FRACTION else NEEDLE_SNAP_MIN
            if (abs(diff) > snapThreshold) {
                val dtMs  = dtNs / 1_000_000f
                val alpha = (LERP_BASE_ALPHA * dtMs / 16f).coerceIn(LERP_MIN_ALPHA, LERP_MAX_ALPHA)
                needleValue += diff * alpha
                frameScheduler.request()
            } else {
                needleValue     = targetValue
                lastFrameTimeNs = 0L
                // Aguja en reposo: no se programa ningún redibujado.
            }
        }

        if (!isUnknown) formatValueToBuffer(needleValue)

        // FIX-Q (v12.2): guard contra división por cero cuando maxValue == minValue.
        // Produce NaN en sweepAngle → comportamiento indefinido en drawArc() sobre
        // la PowerVR GE8300 (puede crashar el render thread).
        // Si el rango es inválido, sweepAngle = 0f: aguja en reposo, sin arcos de relleno.
        // Coste en el path normal: una resta Float y una comparación — negligible.
        val range = maxValue - minValue
        val normalized = if (range > 0f) ((needleValue - minValue) / range).coerceIn(0f, 1f) else 0f
        val sweepAngle = normalized * 270f

        canvas.drawArc(rectF, 135f, 270f, false, paintTrack)
        canvas.drawText(label, centerX, centerY + (radius * 0.62f), paintLabel)
        canvas.drawText(unit, centerX, centerY + (radius * 0.90f), paintUnit)

        // 1 — Valor (dinámico). Sin dato → "--" en vez de un número pegado al mínimo.
        if (isUnknown) {
            canvas.drawText(UNKNOWN_VALUE_TEXT, centerX, centerY - (radius * 0.02f), paintValue)
        } else {
            canvas.drawText(valueBuffer, valueBufferStart, valueCharCount,
                centerX, centerY - (radius * 0.02f), paintValue)
        }

        // 3 — Arco alpha ancho (paintFillAlpha: color y strokeWidth inmutables)
        // 4 — Arco brillante estrecho con SweepGradient precalculado fuera de onDraw()
        if (sweepAngle > 0.01f) {
            canvas.drawArc(rectF, 135f, sweepAngle, false, paintFillAlpha)
            canvas.drawArc(rectF, 135f, sweepAngle, false, paintFillShader)
        }

        // 5 — Aguja compacta con relleno limpio y contorno fino.
        canvas.save()
        canvas.translate(centerX, centerY)
        canvas.rotate(135f + sweepAngle)
        if (isMetalGlowEnabled) {
            canvas.drawPath(needlePath, paintNeedleGlowOuter)
            canvas.drawPath(needlePath, paintNeedleGlowMid)
        }
        canvas.drawPath(needlePath, paintNeedleFill)
        canvas.drawPath(needlePath, paintNeedleEdge)
        canvas.drawCircle(0f, 0f, radius * 0.075f, paintNeedleHub)
        canvas.restore()
    }
}
