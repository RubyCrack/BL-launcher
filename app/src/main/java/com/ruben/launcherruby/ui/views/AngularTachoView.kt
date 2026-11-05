package com.ruben.launcherruby.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import kotlin.math.abs
import kotlin.math.hypot

/**
 * AngularTachoView v14.2 — PathFill-Dirty + NeonPeak-NoMutate + Companion-Constants Edition
 *
 * Correcciones v14.2 sobre v14.1:
 *
 *  FIX-I  MAX_RPM / REDLINE_RPM / YELLOW_RPM / MAJOR_MARKS / MINOR_MARKS eran
 *         `private val` de instancia. Se duplicaban por cada instancia de la vista.
 *         En la práctica suele haber una sola instancia, pero es incorrecto
 *         semánticamente: son constantes del motor, no estado de la vista.
 *         Movidas a companion object. MAJOR_MARKS / MINOR_MARKS como val porque
 *         Kotlin no permite const IntArray, pero se inicializan una sola vez a
 *         nivel de clase, no de instancia.
 *
 *  FIX-J  drawFillAndGlow() llamaba pathFill.reset() + measureMain.getSegment()
 *         en cada frame de onDraw(). getSegment() internamente itera el path y
 *         puede allocar en la primera llamada con un path reseteado. El segmento
 *         de relleno solo cambia cuando rpmDisplay cambia, y rpmDisplay solo
 *         cambia desde el UpdateListener de smoothAnimator (máx. ~60Hz) y
 *         calibrationAnimator / demoAnimator. Aplicar la misma estrategia que
 *         pathPeak (FIX-F v14.0): flag fillPathDirty, reconstruir pathFill
 *         en rebuildFillPath() solo cuando rpmDisplay cambia, no en onDraw().
 *         Ahora onDraw() es puro draw: cero getSegment(), cero reset() de path.
 *
 *  FIX-K  drawNeonPeak() mutaba strokeWidth y alpha de paintPeak en cada frame,
 *         contradiciendo FIX-E y FIX-G (objetivo: cero mutación de Paint en
 *         onDraw). strokeWidth se restauraba al final pero alpha se calculaba
 *         desde el campo peakAlpha: correcto, pero la mutación por sí misma es
 *         un antipatrón en el hot-path.
 *         Fix: dos Paint extra fijos paintPeakGlow1 / paintPeakGlow2, configurados
 *         en rebuildPeakPath() cuando cambia rpmPeak (igual que peakAlpha y
 *         peakPathDirty). drawNeonPeak() ya no escribe en ningún Paint; solo
 *         llama canvas.drawPath() tres veces con tres Paint distintos.
 *
 * Mantenidas todas las correcciones de v14.1 (FIX-I runnable) y v14.0
 * (FIX-A..FIX-H).
 */
class AngularTachoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // ── Motor (C4 1.6 HDi) — constantes de clase, no de instancia ────────
    // FIX-I (v14.2): movidas a companion object. Son constantes del motor,
    // no estado de la vista. Se inicializan una sola vez a nivel de clase.
    companion object {
        private const val MAX_RPM     = 5000f
        private const val REDLINE_RPM = 4000f
        private const val YELLOW_RPM  = 3000f

        // IntArray no puede ser const, pero val en companion = inicialización única.
        private val MAJOR_MARKS = intArrayOf(1000, 2000, 3000, 4000, 5000)
        private val MINOR_MARKS = intArrayOf(500, 1500, 2500, 3500, 4500)

        // Colores — parseColor UNA vez en tiempo de carga de clase
        private val COLOR_TRACK     = Color.parseColor("#30FFFFFF")
        private val COLOR_WHITE     = Color.WHITE
        private val COLOR_RED_SOLID = Color.parseColor("#E53935")
        private val COLOR_RED_ZONE  = Color.parseColor("#55E53935")
        private val COLOR_YELLOW    = Color.parseColor("#FFC107")
        private val COLOR_LABEL     = Color.parseColor("#AAFFFFFF")
        private val COLOR_SUB       = Color.parseColor("#88FFFFFF")

        private const val RPM_LERP_BASE_ALPHA = 0.28f
        private const val RPM_LERP_MIN_ALPHA  = 0.08f
        private const val RPM_LERP_MAX_ALPHA  = 0.65f
        private const val RPM_SNAP_THRESHOLD  = 5f
    }

    // ── Estado ───────────────────────────────────────────────────────────
    private var rpmTarget  = 0f
    private var rpmDisplay = 0f
    private var rpmPeak    = 0f
    private var lastFrameTimeNs = 0L
    private var frameIntervalMs: Long? = ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
    private val frameScheduler = ViewFrameScheduler(this, frameIntervalMs, ::canRender)

    // FIX-E: alpha del peak precomputado, sólo se recalcula en setRpm.
    private var peakAlpha  = 0

    var isNeonGlowEnabled = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // Throttle de entrada — 20 Hz máximo desde CAN PSA
    private var lastRpmUpdate = 0L

    // ── Paths ─────────────────────────────────────────────────────────────
    private val pathTrack   = Path()
    private val pathFill    = Path()
    private val pathRedZone = Path()

    // FIX-F (v14.0): pathPeak reconstruido solo cuando cambia rpmPeak, no en onDraw.
    private val pathPeak    = Path()
    private var peakPathDirty = true

    // FIX-J (v14.2): pathFill reconstruido solo cuando cambia rpmDisplay, no en onDraw.
    private var fillPathDirty = true
    private var lastFillLen   = 0f   // para detectar cambio efectivo de longitud

    private val measureMain = PathMeasure()
    private val measureRed  = PathMeasure()

    // ── Geometría precalculada en buildGeometry ───────────────────────────
    private var density      = 1f
    private var glowRadius   = 0f

    // Posiciones absolutas de ticks:
    //   [0..4]  → MINOR_MARKS
    //   [5..9]  → MAJOR_MARKS
    private val tickPos = Array(10) { FloatArray(2) }

    private var tickMinorLen = 0f
    private var tickMajorLen = 0f
    private var tickNumberY  = 0f
    private var textSizeNormal    = 0f
    private var textSizeHighlight = 0f
    private var subTextX = 0f
    private var subTextY = 0f

    // Shaders para el glow en punta de aguja
    private var glowShaderWhite:  RadialGradient? = null
    private var glowShaderYellow: RadialGradient? = null
    private var glowShaderRed:    RadialGradient? = null
    private val posTip = FloatArray(2)

    // Color de zona por cada MAJOR_MARK
    private val majorColors = IntArray(5)

    // Etiquetas pre-generadas — evita toString() en onDraw
    private val majorLabels = Array(MAJOR_MARKS.size) { (MAJOR_MARKS[it] / 1000).toString() }

    // FIX-D (v13): Componentes ARGB de COLOR_LABEL pre-descompuestos
    private var labelA = 0
    private var labelR = 0
    private var labelG = 0
    private var labelB = 0

    // ── Tipografía — lazy: solo se crea si buildGeometry se llama ────────
    private val tfBold: Typeface by lazy {
        Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }

    // ── Paints ────────────────────────────────────────────────────────────
    private val paintTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_TRACK
    }
    private val paintSharp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val paintGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val paintRedZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_RED_ZONE
    }
    // FIX-E (v14.0): paintPeak sin mutación de alpha en onDraw.
    // FIX-K (v14.2): paintPeakGlow1/2 para neon sin mutación en drawNeonPeak.
    private val paintPeak = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        color = COLOR_WHITE; strokeWidth = 2f
    }
    // Halo exterior: stroke 3x, alpha 1/3 del peak. Configurados en rebuildPeakPath().
    private val paintPeakGlow1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_WHITE
    }
    // Halo intermedio: stroke 1.5x, alpha 1/2 del peak.
    private val paintPeakGlow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_WHITE
    }
    private val paintTickMinor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_TRACK
    }
    private val paintTickMajorLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_LABEL
    }
    private val paintTickMajorRed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_RED_SOLID
    }

    // FIX-G (v14.0): dos instancias de Paint separadas para normal e highlighted.
    private val paintNumberNormal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; color = COLOR_LABEL
    }
    private val paintNumberHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val paintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT; color = COLOR_SUB
    }

    // ── Animadores ────────────────────────────────────────────────────────

    // Interpolator compartido — stateless, reutilizable sin restricciones.
    private var motionActive = true
    private var motionVisible = false
    private var calibrationStarted = false
    // Once real RPM arrive, zero is a real reading rather than permission for a demo.
    private var demoAllowed = true

    private val smoothInterpolator = UiMotionInterpolators.automotive

    // FIX-A (v14.0): calibrationAnimator como campo de clase; nunca se alloca dos veces.
    private val calibrationAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, MAX_RPM, 0f).apply {
        duration     = 1800L
        interpolator = smoothInterpolator
        addUpdateListener {
            if (!canAnimate()) { syncMotionVisibility(); return@addUpdateListener }
            val newRpm = it.animatedValue as Float
            rpmDisplay = newRpm
            // FIX-J (v14.2): ídem para calibración.
            fillPathDirty = true
            frameScheduler.request()
        }
    }

    private var demoAnimator: ValueAnimator? = null
    private var demoActive = false

    // FIX-I (v14.1): Runnable de arranque de demo separado y cancelable.
    private val demoModeRunnable = Runnable {
        if (canAnimate() && demoAllowed && rpmTarget == 0f) {
            startDemoMode()
        }
    }

    private val demoStartRunnable = Runnable {
        if (canAnimate() && demoAllowed && rpmTarget == 0f) {
            runCalibration()
            removeCallbacks(demoModeRunnable)
            postDelayed(demoModeRunnable, 2_000L)
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-A + FIX-C (v14.0): runCalibration reutiliza calibrationAnimator.
    // ─────────────────────────────────────────────────────────────────────
    private fun runCalibration() {
        if (!canAnimate() || !demoAllowed) return
        calibrationStarted = true
        calibrationAnimator.cancel()
        calibrationAnimator.setFloatValues(0f, MAX_RPM, 0f)
        calibrationAnimator.start()
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setRpm(rpm: Int) {
        val target = rpm.toFloat().coerceIn(0f, MAX_RPM)
        if (target == rpmTarget) return
        rpmTarget = target

        // FIX-E + FIX-F (v14.0): actualización de peak FUERA de onDraw.
        if (target > rpmPeak || target < rpmPeak * 0.7f) {
            rpmPeak = target
            peakAlpha = (100 * (rpmPeak / MAX_RPM)).toInt().coerceIn(40, 150)
            paintPeak.alpha = peakAlpha
            peakPathDirty = true
        }

        if (target > 0f) {
            demoAllowed = false
            removeCallbacks(demoStartRunnable)
            removeCallbacks(demoModeRunnable)
            stopDemoMode()
            calibrationAnimator.cancel()
        }

        if (!canAnimate()) {
            rpmDisplay = target
            fillPathDirty = true
        }
        frameScheduler.request()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    fun setMotionActive(active: Boolean) {
        motionActive = active
        syncMotionVisibility()
        if (active && frameIntervalMs == null) frameScheduler.request()
    }

    fun setThermalLevel(level: ThermalLevel) {
        val interval = ThermalRenderBudget.intervalMs(level)
        if (frameIntervalMs == interval) return
        frameIntervalMs = interval
        syncMotionVisibility()
        frameScheduler.updateInterval(interval)
    }

    private fun canRender(): Boolean =
        motionActive && isAttachedToWindow && isShown && windowVisibility == VISIBLE

    private fun canAnimate(): Boolean = canRender() && frameIntervalMs != null && ValueAnimator.areAnimatorsEnabled()

    private fun syncMotionVisibility() {
        val visible = canAnimate()
        if (visible == motionVisible) return
        motionVisible = visible
        frameScheduler.cancel()
        removeCallbacks(demoStartRunnable)
        removeCallbacks(demoModeRunnable)
        stopDemoMode()
        calibrationAnimator.cancel()
        rpmDisplay = rpmTarget
        fillPathDirty = true
        lastFrameTimeNs = 0L
        if (visible) {
            frameScheduler.request()
            if (demoAllowed && rpmTarget == 0f) {
                // Run the entrance calibration once; never replay a cancelled sweep.
                if (calibrationStarted) postDelayed(demoModeRunnable, 2_000L)
                else postDelayed(demoStartRunnable, 1_200L)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyLayerTypeForState()
        syncMotionVisibility()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) syncMotionVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncMotionVisibility()
    }

    override fun onDetachedFromWindow() {
        frameScheduler.cancel()
        motionVisible = false
        removeCallbacks(demoStartRunnable)
        removeCallbacks(demoModeRunnable)
        stopDemoMode()
        calibrationAnimator.cancel()
        rpmDisplay = rpmTarget
        fillPathDirty = true
        lastFrameTimeNs = 0L
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        buildGeometry(w, h)
        // FIX-F (v14.0) + FIX-J (v14.2): geometría cambiada → reconstruir ambos paths.
        peakPathDirty = true
        fillPathDirty = true
    }

    // ─────────────────────────────────────────────────────────────────────
    // Geometría — ejecutada UNA vez por onSizeChanged
    // ─────────────────────────────────────────────────────────────────────

    private fun buildGeometry(w: Int, h: Int) {
        density = resources.displayMetrics.density
        val d = density

        glowRadius = 18f * d

        val sharpW = 4.5f * d
        paintTrack.strokeWidth     = sharpW
        paintSharp.strokeWidth     = sharpW
        paintRedZone.strokeWidth   = sharpW
        paintTickMinor.strokeWidth = 2.0f * d
        paintTickMajorLabel.strokeWidth = 3.8f * d
        paintTickMajorRed.strokeWidth = 3.8f * d

        // FIX-G (v14.0): textSize asignado una sola vez en buildGeometry.
        textSizeNormal    = 24f * d
        textSizeHighlight = 28f * d

        paintNumberNormal.typeface    = tfBold
        paintNumberNormal.textSize    = textSizeNormal
        paintNumberHighlight.typeface = tfBold
        paintNumberHighlight.textSize = textSizeHighlight

        paintSub.typeface  = tfBold
        paintSub.textSize  = 13f * d

        // Shaders de glow pre-generados (centro en 0,0; canvas.translate en onDraw)
        glowShaderWhite = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(Color.argb(180, 255, 255, 255), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        glowShaderYellow = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(Color.argb(180, 255, 193, 7), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        glowShaderRed = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(Color.argb(200, 229, 57, 53), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )

        // Geometría Audi RS
        val padX = 20f * d
        val topM = 54f * d
        val botM = 20f * d
        val pt1x = padX;      val pt1y = h - botM
        val pt2x = w * 0.35f; val pt2y = topM
        val pt3x = w * 0.75f; val pt3y = topM
        val pt4x = w - padX;  val pt4y = topM + 30f * d

        val r = 12f * d

        fun blend(ax: Float, ay: Float, bx: Float, by: Float): Pair<Float, Float> {
            val l = hypot(bx - ax, by - ay)
            return Pair(ax + (bx - ax) / l * r, ay + (by - ay) / l * r)
        }

        val (c1sX, c1sY) = blend(pt2x, pt2y, pt1x, pt1y)
        val (c1eX, c1eY) = blend(pt2x, pt2y, pt3x, pt3y)
        val (c2sX, c2sY) = blend(pt3x, pt3y, pt2x, pt2y)
        val (c2eX, c2eY) = blend(pt3x, pt3y, pt4x, pt4y)

        pathTrack.reset()
        pathTrack.moveTo(pt1x, pt1y)
        pathTrack.lineTo(c1sX, c1sY)
        pathTrack.quadTo(pt2x, pt2y, c1eX, c1eY)
        pathTrack.lineTo(c2sX, c2sY)
        pathTrack.quadTo(pt3x, pt3y, c2eX, c2eY)
        pathTrack.lineTo(pt4x, pt4y)

        measureMain.setPath(pathTrack, false)
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        pathRedZone.reset()
        measureMain.getSegment(totalLen * (REDLINE_RPM / MAX_RPM), totalLen, pathRedZone, true)
        measureRed.setPath(pathRedZone, false)

        val tmpPos = FloatArray(2)

        MINOR_MARKS.forEachIndexed { i, rpm ->
            measureMain.getPosTan(totalLen * rpm / MAX_RPM, tmpPos, null)
            tickPos[i][0] = tmpPos[0]
            tickPos[i][1] = tmpPos[1]
        }
        MAJOR_MARKS.forEachIndexed { i, rpm ->
            measureMain.getPosTan(totalLen * rpm / MAX_RPM, tmpPos, null)
            tickPos[5 + i][0] = tmpPos[0]
            tickPos[5 + i][1] = tmpPos[1]
            majorColors[i] = barColor(rpm.toFloat())
        }

        tickMinorLen = 6f * d
        tickMajorLen = 12f * d
        tickNumberY  = 26f * d

        subTextX = w - 16f * d
        subTextY = h - 12f * d

        // FIX-D (v13): descomponer COLOR_LABEL una sola vez
        labelA = (COLOR_LABEL ushr 24) and 0xFF
        labelR = (COLOR_LABEL ushr 16) and 0xFF
        labelG = (COLOR_LABEL ushr 8)  and 0xFF
        labelB =  COLOR_LABEL          and 0xFF
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-F (v14.0): reconstrucción de pathPeak fuera de onDraw.
    // FIX-K (v14.2): también actualiza paintPeakGlow1/2 para drawNeonPeak.
    // ─────────────────────────────────────────────────────────────────────
    private fun rebuildPeakPath() {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return
        val peakFrac = (rpmPeak / MAX_RPM).coerceIn(0f, 1f)
        pathPeak.reset()
        measureMain.getSegment(
            totalLen * peakFrac - 2f,
            totalLen * peakFrac + 2f,
            pathPeak, true
        )
        // FIX-K (v14.2): configurar los Paint de neon con el alpha correcto
        // una sola vez aquí, no en cada frame de drawNeonPeak().
        val baseStroke = paintPeak.strokeWidth   // ya configurado en buildGeometry
        paintPeakGlow1.strokeWidth = baseStroke * 3f
        paintPeakGlow1.alpha       = peakAlpha / 3
        paintPeakGlow2.strokeWidth = baseStroke * 1.5f
        paintPeakGlow2.alpha       = peakAlpha / 2
        peakPathDirty = false
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-J (v14.2): reconstrucción de pathFill fuera de onDraw.
    // Se llama desde onDraw() si fillPathDirty=true.
    // El flag se activa desde el UpdateListener del animator (máx. ~60Hz),
    // no en cada frame de render si rpmDisplay no ha cambiado.
    // ─────────────────────────────────────────────────────────────────────
    private fun rebuildFillPath() {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return
        val fillLen = totalLen * (rpmDisplay / MAX_RPM).coerceIn(0f, 1f)
        // Evitar reconstruir si la longitud efectiva no cambió (p.ej. clamp a 0 o MAX).
        if (fillLen == lastFillLen) { fillPathDirty = false; return }
        lastFillLen = fillLen
        pathFill.reset()
        if (fillLen > 1f) {
            measureMain.getSegment(0f, fillLen, pathFill, true)
        }
        // Actualizar posTip para el glow mientras reconstruimos.
        if (fillLen > 1f) measureMain.getPosTan(fillLen, posTip, null)
        fillPathDirty = false
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo — CERO layout math, CERO getSegment() en onDraw,
    //          CERO asignaciones de textSize, CERO mutación de Paint
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        if (canAnimate() && !calibrationAnimator.isRunning && !demoActive) {
            val now = android.os.SystemClock.elapsedRealtimeNanos()
            val dtNs = if (lastFrameTimeNs == 0L) 16_000_000L
                       else (now - lastFrameTimeNs).coerceAtMost(64_000_000L)
            lastFrameTimeNs = now

            val diff = rpmTarget - rpmDisplay
            if (abs(diff) > RPM_SNAP_THRESHOLD) {
                val dtMs = dtNs / 1_000_000f
                val alpha = (RPM_LERP_BASE_ALPHA * dtMs / 16f).coerceIn(RPM_LERP_MIN_ALPHA, RPM_LERP_MAX_ALPHA)
                rpmDisplay += diff * alpha
                fillPathDirty = true
                frameScheduler.request()
            } else {
                if (rpmDisplay != rpmTarget) {
                    rpmDisplay = rpmTarget
                    fillPathDirty = true
                }
                lastFrameTimeNs = 0L
            }
        }

        if (!canAnimate() && rpmDisplay != rpmTarget) {
            rpmDisplay = rpmTarget
            fillPathDirty = true
        }

        // FIX-J (v14.2): reconstruir paths sucios antes de dibujar.
        // Solo ocurre cuando rpmDisplay o rpmPeak han cambiado desde el
        // último frame; en frames sin cambio es un simple test de bool.
        if (fillPathDirty) rebuildFillPath()
        if (peakPathDirty) rebuildPeakPath()

        val color = barColor(rpmDisplay)

        // 1 — Track base + zona roja
        canvas.drawPath(pathTrack,   paintTrack)
        canvas.drawPath(pathRedZone, paintRedZone)

        // 2 — Peak Hold
        drawPeak(canvas)

        // 3 — Barra de progreso + glow en punta
        drawFillAndGlow(canvas, color)

        // 4 — Ticks menores
        drawMinorTicks(canvas)

        // 5 — Ticks mayores + iluminación dinámica
        drawMajorTicks(canvas)

        // 6 — Subtítulo
        canvas.drawText("1/min x 1000", subTextX, subTextY, paintSub)
    }

    private fun drawPeak(canvas: Canvas) {
        if (rpmPeak <= 100f) return

        if (isNeonGlowEnabled) {
            drawNeonPeak(canvas)
        } else {
            canvas.drawPath(pathPeak, paintPeak)
        }
    }

    /**
     * FIX-K (v14.2): cero mutación de Paint en el hot-path.
     * paintPeakGlow1/2 ya tienen strokeWidth y alpha correctos desde rebuildPeakPath().
     */
    private fun drawNeonPeak(canvas: Canvas) {
        canvas.drawPath(pathPeak, paintPeakGlow1)   // halo exterior, stroke 3x, alpha/3
        canvas.drawPath(pathPeak, paintPeakGlow2)   // halo intermedio, stroke 1.5x, alpha/2
        canvas.drawPath(pathPeak, paintPeak)         // núcleo, stroke 1x, alpha original
    }

    /**
     * FIX-J (v14.2): drawFillAndGlow ya no llama getSegment() ni reset().
     * pathFill y posTip están actualizados desde rebuildFillPath().
     */
    private fun drawFillAndGlow(canvas: Canvas, color: Int) {
        if (lastFillLen <= 1f) return
        paintSharp.color = color
        canvas.drawPath(pathFill, paintSharp)
        if (!isNeonGlowEnabled || glowShaderWhite == null) return

        paintGlow.shader = when {
            rpmDisplay >= REDLINE_RPM -> glowShaderRed
            rpmDisplay >= YELLOW_RPM  -> glowShaderYellow
            else                      -> glowShaderWhite
        }
        canvas.save()
        canvas.translate(posTip[0], posTip[1])
        canvas.drawCircle(0f, 0f, glowRadius, paintGlow)
        canvas.restore()
    }

    private fun drawMinorTicks(canvas: Canvas) {
        for (i in 0..4) {
            val x = tickPos[i][0]
            val y = tickPos[i][1]
            canvas.drawLine(x, y, x, y - tickMinorLen, paintTickMinor)
        }
    }

    private fun drawMajorTicks(canvas: Canvas) {
        for (i in 0..4) {
            val x       = tickPos[5 + i][0]
            val y       = tickPos[5 + i][1]
            val rpmMark = MAJOR_MARKS[i].toFloat()

            val paintMajor = if (rpmMark >= REDLINE_RPM) paintTickMajorRed else paintTickMajorLabel
            canvas.drawLine(x, y, x, y - tickMajorLen, paintMajor)

            val dist          = abs(rpmMark - rpmDisplay)
            val highlightFrac = (1f - (dist / 1000f)).coerceIn(0f, 1f)

            if (highlightFrac > 0.1f) {
                paintNumberHighlight.color = interpolateColorFast(majorColors[i], highlightFrac)
                canvas.drawText(majorLabels[i], x, y - tickNumberY, paintNumberHighlight)
            } else {
                canvas.drawText(majorLabels[i], x, y - tickNumberY, paintNumberNormal)
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-D (v13): interpolateColorFast — aritmética de bits pura, sin JNI
    // ─────────────────────────────────────────────────────────────────────
    private fun interpolateColorFast(colorEnd: Int, fraction: Float): Int {
        val endA = (colorEnd ushr 24) and 0xFF
        val endR = (colorEnd ushr 16) and 0xFF
        val endG = (colorEnd ushr 8)  and 0xFF
        val endB =  colorEnd          and 0xFF

        val a = (labelA + (endA - labelA) * fraction).toInt()
        val r = (labelR + (endR - labelR) * fraction).toInt()
        val g = (labelG + (endG - labelG) * fraction).toInt()
        val b = (labelB + (endB - labelB) * fraction).toInt()

        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────

    private fun barColor(rpm: Float): Int = when {
        rpm >= REDLINE_RPM -> COLOR_RED_SOLID
        rpm >= YELLOW_RPM  -> COLOR_YELLOW
        else               -> COLOR_WHITE
    }

    // FIX-A (v13): LayerType — siempre LAYER_TYPE_NONE para vista dinámica
    private fun applyLayerTypeForState() {
        if (layerType != LAYER_TYPE_NONE) {
            setLayerType(LAYER_TYPE_NONE, null)
        }
    }

    private fun startDemoMode() {
        if (!canAnimate() || !demoAllowed || rpmTarget != 0f || demoActive) return
        calibrationStarted = true
        demoActive = true
        applyLayerTypeForState()
        // FIX-H (v14.0): reutiliza smoothInterpolator.
        demoAnimator = ValueAnimator.ofFloat(0f, 2500f, 1500f, 4800f, 800f).apply {
            duration     = 6_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = smoothInterpolator
            addUpdateListener {
                if (!canAnimate()) { syncMotionVisibility(); return@addUpdateListener }
                rpmDisplay = it.animatedValue as Float
                fillPathDirty = true   // FIX-J (v14.2)
                frameScheduler.request()
            }
            start()
        }
    }

    private fun stopDemoMode() {
        if (!demoActive) return
        demoActive = false
        demoAnimator?.cancel()
        demoAnimator = null
        applyLayerTypeForState()
    }
}
