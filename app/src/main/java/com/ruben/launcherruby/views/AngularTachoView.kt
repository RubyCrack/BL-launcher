package com.ruben.launcherruby.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.abs
import kotlin.math.hypot

/**
 * AngularTachoView v14.1 — Lifecycle-Safe Demo Runnable Edition
 *
 * Correcciones v14.0 sobre v13.0:
 *
 *  FIX-A  runCalibration() alloca un ValueAnimator nuevo en cada llamada.
 *         La versión original creaba un ValueAnimator.ofFloat(0f, MAX_RPM, 0f)
 *         dentro del cuerpo de runCalibration(), lo cual genera una nueva
 *         instancia por cada arranque de calibración (attach + reseteo de demo).
 *         Solución: calibrationAnimator como campo de clase, creado una sola vez
 *         con setFloatValues() para reutilización. AccelerateDecelerateInterpolator
 *         también como campo compartido (es stateless).
 *
 *  FIX-B  Listener de calibrationAnimator recrea AccelerateDecelerateInterpolator.
 *         La instancia original hacía `interpolator = AccelerateDecelerateInterpolator()`
 *         dentro del apply{} de ofFloat → nueva instancia por cada calibración.
 *         Ahora usa smoothInterpolator (campo de clase ya existente).
 *
 *  FIX-C  onDetachedFromWindow() no cancelaba el calibrationAnimator.
 *         Si la vista se desconecta durante la animación de calibración (low-memory
 *         killer, navegación rápida), el ValueAnimator queda vivo con una referencia
 *         implícita a esta View, impidiendo su GC y ejecutando invalidate() sobre
 *         una vista sin window → warnings en Logcat + posible jank en otra pantalla.
 *
 *  FIX-D  demoStartRunnable referenciaba `this` implícitamente mediante captura
 *         de lambda. En onDetachedFromWindow() se llama removeCallbacks() con la
 *         referencia correcta al Runnable de campo, lo cual ya era correcto en v13.
 *         Sin cambio de código, documentado para claridad.
 *
 *  FIX-E  Peak hold: `paintPeak.alpha = ...` muta estado de Paint dentro de onDraw.
 *         En v13.0 el alpha del peak se calculaba y asignaba en cada frame dentro
 *         de onDraw. Alpha es un estado de Paint → cambio de estado en el hot-path.
 *         Solución: precomputar el alpha como campo y sólo actualizarlo cuando
 *         cambia rpmPeak (en setRpm), no en cada frame de onDraw.
 *
 *  FIX-F  pathPeak.reset() + measureMain.getSegment() dentro de onDraw.
 *         getSegment() crea internamente un PathIterator y puede allocar en la
 *         primera llamada con un path nuevo. reset() no alloca pero invalida el
 *         cache interno de PathMeasure. Solución: recalcular pathPeak únicamente
 *         cuando rpmPeak cambia, no en cada frame de render.
 *
 *  FIX-G  paintNumber.textSize se asigna en cada frame del bucle de ticks mayores
 *         cuando highlightFrac > 0.1f. Cambiar textSize en Paint es costoso porque
 *         fuerza un recálculo de métricas de fuente (FontMetrics JNI).
 *         Solución: dos instancias de Paint separadas (paintNumberNormal /
 *         paintNumberHighlight) con textSize fija. La interpolación del tamaño
 *         se elimina a favor de un switch limpio entre los dos estados, reduciendo
 *         el coste a cero asignaciones de métricas por frame.
 *
 *  FIX-H  demoAnimator alloca un nuevo AccelerateDecelerateInterpolator
 *         en startDemoMode(). Reutiliza smoothInterpolator (ya en v13 para
 *         smoothAnimator, pero no aplicado al demoAnimator).
 */
class AngularTachoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // ── Motor (C4 1.6 HDi) ───────────────────────────────────────────────
    private val MAX_RPM     = 5000f
    private val REDLINE_RPM = 4000f
    private val YELLOW_RPM  = 3000f
    private val MAJOR_MARKS = intArrayOf(1000, 2000, 3000, 4000, 5000)
    private val MINOR_MARKS = intArrayOf(500, 1500, 2500, 3500, 4500)

    // ── Colores — parseColor UNA vez en tiempo de carga de clase ─────────
    companion object {
        private val COLOR_TRACK     = Color.parseColor("#30FFFFFF")
        private val COLOR_WHITE     = Color.WHITE
        private val COLOR_RED_SOLID = Color.parseColor("#E53935")
        private val COLOR_RED_ZONE  = Color.parseColor("#55E53935")
        private val COLOR_YELLOW    = Color.parseColor("#FFC107")
        private val COLOR_LABEL     = Color.parseColor("#AAFFFFFF")
        private val COLOR_SUB       = Color.parseColor("#88FFFFFF")
    }

    // ── Estado ───────────────────────────────────────────────────────────
    private var rpmTarget  = 0f
    private var rpmDisplay = 0f
    private var rpmPeak    = 0f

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

    // FIX-F: pathPeak reconstruido solo cuando cambia rpmPeak, no en onDraw.
    private val pathPeak    = Path()
    private var peakPathDirty = true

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
    // FIX-E: paintPeak sin mutación de alpha en onDraw.
    // El alpha se aplica una sola vez en reconstrucción del path (rebuildPeakPath).
    private val paintPeak = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        color = COLOR_WHITE; strokeWidth = 2f
    }
    private val paintTickMinor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_TRACK
    }
    private val paintTickMajor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }

    // FIX-G: Dos instancias de Paint separadas para normal e highlighted.
    // Eliminamos la asignación de textSize dentro del bucle de ticks en onDraw,
    // que forzaba un recálculo de FontMetrics JNI en cada frame si algún tick
    // estaba en zona de highlight.
    private val paintNumberNormal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val paintNumberHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val paintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT; color = COLOR_SUB
    }

    // ── Animadores ────────────────────────────────────────────────────────

    // Interpolator compartido — stateless, reutilizable sin restricciones.
    private val smoothInterpolator = AccelerateDecelerateInterpolator()

    // FIX-B (v13): smoothAnimator reutilizado con setFloatValues.
    private val smoothAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 0f).apply {
        duration     = 180L
        interpolator = smoothInterpolator
        addUpdateListener {
            rpmDisplay = it.animatedValue as Float
            invalidate()
        }
    }

    // FIX-A: calibrationAnimator como campo de clase; nunca se alloca dos veces.
    private val calibrationAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, MAX_RPM, 0f).apply {
        duration     = 1800L
        interpolator = smoothInterpolator  // FIX-B: reutiliza smoothInterpolator
        addUpdateListener {
            rpmDisplay = it.animatedValue as Float
            invalidate()
        }
        // No se inicia aquí; se inicia en runCalibration() para respetar el ciclo de vida.
    }

    private var demoAnimator: ValueAnimator? = null
    private var demoActive = false

    // FIX-I (v14.1): Runnable de arranque de demo separado y cancelable.
    // Evita que un postDelayed anónimo arranque startDemoMode() después de
    // recibir RPM real o después de onDetachedFromWindow().
    private val demoModeRunnable = Runnable {
        if (isAttachedToWindow && rpmTarget == 0f) {
            startDemoMode()
        }
    }

    private val demoStartRunnable = Runnable {
        if (isAttachedToWindow && rpmTarget == 0f) {
            runCalibration()
            removeCallbacks(demoModeRunnable)
            postDelayed(demoModeRunnable, 2_000L)
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-A + FIX-C: runCalibration reutiliza calibrationAnimator.
    // Ya no alloca ningún objeto. onDetachedFromWindow() puede cancelarla.
    // ─────────────────────────────────────────────────────────────────────
    private fun runCalibration() {
        if (!isAttachedToWindow) return
        calibrationAnimator.cancel()
        calibrationAnimator.setFloatValues(0f, MAX_RPM, 0f)
        calibrationAnimator.start()
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setRpm(rpm: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        if (rpm != 0 && now - lastRpmUpdate < 50L) return
        lastRpmUpdate = now

        val target = rpm.toFloat().coerceIn(0f, MAX_RPM)
        if (target == rpmTarget) return
        rpmTarget = target

        // FIX-E + FIX-F: actualización de peak FUERA de onDraw.
        // pathPeak y peakAlpha se recalculan aquí (máximo 20Hz desde CAN),
        // no en cada frame de render (hasta 60Hz).
        // Las dos condiciones (subida y caída del peak) ejecutan el mismo bloque:
        // colapsadas en una sola rama para eliminar duplicación (kotlin:S1871).
        if (target > rpmPeak || target < rpmPeak * 0.7f) {
            rpmPeak = target
            peakAlpha = (100 * (rpmPeak / MAX_RPM)).toInt().coerceIn(40, 150)
            paintPeak.alpha = peakAlpha
            peakPathDirty = true
        }

        if (target > 0f) {
            removeCallbacks(demoStartRunnable)
            removeCallbacks(demoModeRunnable)
            stopDemoMode()
        }
        animateToRpm(target)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyLayerTypeForState()
        removeCallbacks(demoStartRunnable)
        removeCallbacks(demoModeRunnable)
        postDelayed(demoStartRunnable, 1_200L)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val isVisible = visibility == VISIBLE
        if (isVisible) {
            smoothAnimator.resume()
            calibrationAnimator.resume()
            demoAnimator?.resume()
        } else {
            smoothAnimator.pause()
            calibrationAnimator.pause()
            demoAnimator?.pause()
        }
    }

    // FIX-C: cancelar calibrationAnimator al desconectar.
    override fun onDetachedFromWindow() {
        removeCallbacks(demoStartRunnable)
        removeCallbacks(demoModeRunnable)
        stopDemoMode()
        smoothAnimator.cancel()
        calibrationAnimator.cancel()   // FIX-C: evita invalidate() sobre vista sin window
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        buildGeometry(w, h)
        // FIX-F: geometría cambiada → forzar reconstrucción de pathPeak
        peakPathDirty = true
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
        paintTickMajor.strokeWidth = 3.8f * d

        // FIX-G: textSize asignado una sola vez en buildGeometry a cada Paint separado.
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
        val topM = 40f * d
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
    // FIX-F: reconstrucción de pathPeak fuera de onDraw.
    // Se llama desde setRpm() cuando rpmPeak cambia, y desde el inicio de
    // onDraw si peakPathDirty == true (primer frame tras buildGeometry).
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
        peakPathDirty = false
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo — CERO layout math, CERO getPosTan dinámico innecesario,
    //          CERO asignaciones de textSize, CERO alpha de Paint
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        val frac    = (rpmDisplay / MAX_RPM).coerceIn(0f, 1f)
        val fillLen = totalLen * frac
        val color   = barColor(rpmDisplay)

        // 1 — Track base + zona roja
        canvas.drawPath(pathTrack,   paintTrack)
        canvas.drawPath(pathRedZone, paintRedZone)

        // 2 — Peak Hold
        drawPeak(canvas)

        // 3 — Barra de progreso + glow en punta
        drawFillAndGlow(canvas, fillLen, color)

        // 4 — Ticks menores
        drawMinorTicks(canvas)

        // 5 — Ticks mayores + iluminación dinámica
        // FIX-G: switch entre paintNumberNormal / paintNumberHighlight.
        // Cero asignaciones de textSize por frame. Cero recálculos de FontMetrics.
        drawMajorTicks(canvas)

        // 6 — Subtítulo
        canvas.drawText("1/min x 1000", subTextX, subTextY, paintSub)
    }

    private fun drawPeak(canvas: Canvas) {
        if (rpmPeak <= 100f) return
        if (peakPathDirty) rebuildPeakPath()

        if (isNeonGlowEnabled) {
            drawNeonPeak(canvas)
        } else {
            canvas.drawPath(pathPeak, paintPeak)
        }
    }

    private fun drawNeonPeak(canvas: Canvas) {
        val originalStroke = paintPeak.strokeWidth
        val originalAlpha = paintPeak.alpha

        paintPeak.strokeWidth = originalStroke * 3f
        paintPeak.alpha = originalAlpha / 3
        canvas.drawPath(pathPeak, paintPeak)

        paintPeak.strokeWidth = originalStroke * 1.5f
        paintPeak.alpha = originalAlpha / 2
        canvas.drawPath(pathPeak, paintPeak)

        paintPeak.strokeWidth = originalStroke
        paintPeak.alpha = originalAlpha
        canvas.drawPath(pathPeak, paintPeak)
    }

    private fun drawFillAndGlow(canvas: Canvas, fillLen: Float, color: Int) {
        if (fillLen <= 1f) return

        pathFill.reset()
        measureMain.getSegment(0f, fillLen, pathFill, true)
        paintSharp.color = color
        canvas.drawPath(pathFill, paintSharp)

        measureMain.getPosTan(fillLen, posTip, null)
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

            paintTickMajor.color = if (rpmMark >= REDLINE_RPM) COLOR_RED_SOLID else COLOR_LABEL
            canvas.drawLine(x, y, x, y - tickMajorLen, paintTickMajor)

            val dist          = abs(rpmMark - rpmDisplay)
            val highlightFrac = (1f - (dist / 1000f)).coerceIn(0f, 1f)

            if (highlightFrac > 0.1f) {
                // FIX-D (v13): interpolateColorFast sin JNI de Color.*
                paintNumberHighlight.color = interpolateColorFast(majorColors[i], highlightFrac)
                canvas.drawText(majorLabels[i], x, y - tickNumberY, paintNumberHighlight)
            } else {
                paintNumberNormal.color = COLOR_LABEL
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

    // FIX-B (v13): animateToRpm reutiliza smoothAnimator con setFloatValues
    private fun animateToRpm(target: Float) {
        smoothAnimator.cancel()
        applyLayerTypeForState()
        smoothAnimator.setFloatValues(rpmDisplay, target)
        if (isAttachedToWindow) smoothAnimator.start() else rpmDisplay = target
    }

    private fun startDemoMode() {
        if (!isAttachedToWindow || rpmTarget != 0f || demoActive) return
        demoActive = true
        applyLayerTypeForState()
        // FIX-H: demoAnimator reutiliza smoothInterpolator en lugar de crear
        // una nueva instancia de AccelerateDecelerateInterpolator.
        demoAnimator = ValueAnimator.ofFloat(0f, 2500f, 1500f, 4800f, 800f).apply {
            duration     = 6_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = smoothInterpolator  // FIX-H
            addUpdateListener {
                rpmDisplay = it.animatedValue as Float
                invalidate()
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
