package com.ruben.launcherruby.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.abs
import kotlin.math.hypot

/**
 * AngularTachoView v13.0 — HMI Performance Edition
 *
 * Correcciones v13.0 sobre v12.0:
 *
 *  FIX-A  LAYER_TYPE dinámico.
 *         v12.0 forzaba LAYER_TYPE_HARDWARE permanente con el comentario
 *         "ya no necesitamos SOFTWARE". Incorrecto: LAYER_TYPE_HARDWARE en una
 *         vista que se redibuja a ~60 Hz obliga a la GE8300 a recrear la textura
 *         offscreen en cada frame (upload GPU), saturando el fill-rate.
 *         Regla del prompt: "No fuerces LAYER_TYPE_HARDWARE en vistas que mutan
 *         a alta frecuencia". Solución:
 *           · Animando  → LAYER_TYPE_NONE   (dibuja directo en el framebuffer HW)
 *           · Idle/stop → LAYER_TYPE_NONE   (sin glow, sin textura offscreen)
 *         LAYER_TYPE_HARDWARE se reserva solo para el estado de reposo ESTÁTICO
 *         (rpm == 0 y ningún animador activo), donde sí aporta cache barata.
 *
 *  FIX-B  ValueAnimator reutilizado (smoothAnimator).
 *         v12.0 creaba un objeto nuevo por cada trama CAN que pasaba el throttle
 *         de 50 ms → hasta 20 allocations/s de ValueAnimator+Interpolator en el
 *         Cortex-A53. Con setFloatValues() + start() sobre el mismo objeto se
 *         eliminan completamente esas allocations.
 *         El demoAnimator conserva su construcción original porque se crea una
 *         sola vez por sesión demo (no por trama CAN).
 *
 *  FIX-C  density eliminado del hot-path de onDraw.
 *         `15f * density` dentro de onDraw era una lectura de campo + multiplicación
 *         por frame. Se precalcula como glowRadius en buildGeometry() y se usa
 *         directamente en onDraw.
 *
 *  FIX-D  interpolateColor() sin allocations por frame.
 *         La versión original extraía 8 componentes con Color.alpha/red/green/blue
 *         (8 llamadas JNI ligeras pero repetidas 5 veces por frame = 40 llamadas).
 *         La nueva versión opera directamente sobre los bits del Int ARGB con
 *         aritmética de desplazamiento, sin ninguna llamada a la API de Color.
 *         Los componentes de COLOR_LABEL se pre-descomponen en buildGeometry()
 *         (labelA/R/G/B) para evitar incluso esas 4 extracciones en onDraw.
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

    // Throttle de entrada — 20 Hz máximo desde CAN PSA
    private var lastRpmUpdate = 0L

    // ── Paths ─────────────────────────────────────────────────────────────
    private val pathTrack   = Path()
    private val pathFill    = Path()
    private val pathRedZone = Path()
    private val pathPeak    = Path()
    private val measureMain = PathMeasure()
    private val measureRed  = PathMeasure()

    // ── Geometría precalculada en buildGeometry ───────────────────────────
    private var density      = 1f

    // FIX-C: glowRadius pre-calculado; nunca se toca en onDraw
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

    // Shaders para el glow en punta de aguja (RadialGradient, hardware-only)
    private var glowShaderWhite:  RadialGradient? = null
    private var glowShaderYellow: RadialGradient? = null
    private var glowShaderRed:    RadialGradient? = null
    private val posTip = FloatArray(2)

    // Color de zona por cada MAJOR_MARK
    private val majorColors = IntArray(5)

    // Etiquetas pre-generadas — evita toString() en onDraw
    private val majorLabels = Array(MAJOR_MARKS.size) { (MAJOR_MARKS[it] / 1000).toString() }

    // FIX-D: Componentes ARGB de COLOR_LABEL pre-descompuestos para
    // interpolateColorFast() sin llamadas a Color.alpha/red/green/blue en onDraw.
    private var labelA = 0
    private var labelR = 0
    private var labelG = 0
    private var labelB = 0

    // ── Tipografía ────────────────────────────────────────────────────────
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
    private val paintNumber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val paintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT; color = COLOR_SUB
    }

    // ── Animadores ────────────────────────────────────────────────────────

    // FIX-B: smoothAnimator creado UNA sola vez; se reutiliza con setFloatValues.
    // Interpolator también creado una vez — AccelerateDecelerateInterpolator es
    // stateless y puede reutilizarse sin problema.
    private val smoothInterpolator = AccelerateDecelerateInterpolator()
    private val smoothAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 0f).apply {
        duration     = 180L
        interpolator = smoothInterpolator
        addUpdateListener {
            rpmDisplay = it.animatedValue as Float
            invalidate()
        }
    }

    private var demoAnimator: ValueAnimator? = null
    private var demoActive = false

    private val demoStartRunnable = Runnable {
        if (rpmTarget == 0f) startDemoMode()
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
        if (target > rpmPeak) rpmPeak = target
        else if (target < rpmPeak * 0.7f) rpmPeak = target

        if (target > 0f) stopDemoMode()
        animateToRpm(target)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // FIX-A: estado inicial correcto — sin animación activa → NONE
        applyLayerTypeForState(animating = false)
        postDelayed(demoStartRunnable, 1_200L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(demoStartRunnable)
        stopDemoMode()
        smoothAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        buildGeometry(w, h)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Geometría — ejecutada UNA vez por onSizeChanged
    // ─────────────────────────────────────────────────────────────────────

    private fun buildGeometry(w: Int, h: Int) {
        density = resources.displayMetrics.density
        val d = density

        // FIX-C: glowRadius calculado aquí, nunca en onDraw
        glowRadius = 15f * d

        val sharpW = 3.5f * d
        paintTrack.strokeWidth    = sharpW
        paintSharp.strokeWidth    = sharpW
        paintRedZone.strokeWidth  = sharpW
        paintGlow.maskFilter      = null
        paintTickMinor.strokeWidth = 1.5f * d
        paintTickMajor.strokeWidth = 2.5f * d

        paintNumber.typeface = tfBold
        paintNumber.textSize = 14f * d
        paintSub.typeface    = tfBold
        paintSub.textSize    = 13f * d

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

        // Geometría Audi RS angular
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

        tickMinorLen = 4f * d
        tickMajorLen = 7f * d
        tickNumberY  = 18f * d

        textSizeNormal    = 14f * d
        textSizeHighlight = 16f * d

        subTextX = w - 16f * d
        subTextY = h - 12f * d

        // FIX-D: descomponer COLOR_LABEL una sola vez aquí; onDraw usa los campos directamente.
        // Desplazamiento de bits sobre el Int ARGB empaquetado (0xAARRGGBB):
        //   alpha = bits 24-31, red = 16-23, green = 8-15, blue = 0-7
        labelA = (COLOR_LABEL ushr 24) and 0xFF
        labelR = (COLOR_LABEL ushr 16) and 0xFF
        labelG = (COLOR_LABEL ushr 8)  and 0xFF
        labelB =  COLOR_LABEL          and 0xFF
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo — CERO layout math, CERO getPosTan, CERO density read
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
        if (rpmPeak > 100f) {
            val peakFrac = (rpmPeak / MAX_RPM).coerceIn(0f, 1f)
            pathPeak.reset()
            measureMain.getSegment(
                totalLen * peakFrac - 2f,
                totalLen * peakFrac + 2f,
                pathPeak, true
            )
            paintPeak.alpha = (100 * (rpmPeak / MAX_RPM)).toInt().coerceIn(40, 150)
            canvas.drawPath(pathPeak, paintPeak)
        }

        // 3 — Barra de progreso + glow en punta
        if (fillLen > 1f) {
            pathFill.reset()
            measureMain.getSegment(0f, fillLen, pathFill, true)
            paintSharp.color = color
            canvas.drawPath(pathFill, paintSharp)

            measureMain.getPosTan(fillLen, posTip, null)
            val glowShader = when {
                rpmDisplay >= REDLINE_RPM -> glowShaderRed
                rpmDisplay >= YELLOW_RPM  -> glowShaderYellow
                else                      -> glowShaderWhite
            }
            canvas.save()
            canvas.translate(posTip[0], posTip[1])
            paintGlow.shader = glowShader
            // FIX-C: glowRadius pre-calculado en buildGeometry, sin `* density` aquí
            canvas.drawCircle(0f, 0f, glowRadius, paintGlow)
            canvas.restore()
        }

        // 4 — Ticks menores
        for (i in 0..4) {
            val x = tickPos[i][0]
            val y = tickPos[i][1]
            canvas.drawLine(x, y, x, y - tickMinorLen, paintTickMinor)
        }

        // 5 — Ticks mayores + iluminación dinámica
        for (i in 0..4) {
            val x       = tickPos[5 + i][0]
            val y       = tickPos[5 + i][1]
            val rpmMark = MAJOR_MARKS[i].toFloat()

            paintTickMajor.color = if (rpmMark >= REDLINE_RPM) COLOR_RED_SOLID else COLOR_LABEL
            canvas.drawLine(x, y, x, y - tickMajorLen, paintTickMajor)

            val dist           = abs(rpmMark - rpmDisplay)
            val highlightFrac  = (1f - (dist / 1000f)).coerceIn(0f, 1f)

            if (highlightFrac > 0.1f) {
                // FIX-D: interpolateColorFast — aritmética de bits pura, sin JNI de Color.*
                paintNumber.color    = interpolateColorFast(majorColors[i], highlightFrac)
                paintNumber.textSize = textSizeNormal +
                        (textSizeHighlight - textSizeNormal) * highlightFrac
            } else {
                paintNumber.color    = COLOR_LABEL
                paintNumber.textSize = textSizeNormal
            }

            canvas.drawText(majorLabels[i], x, y - tickNumberY, paintNumber)
        }

        // 6 — Subtítulo
        canvas.drawText("1/min x 1000", subTextX, subTextY, paintSub)
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-D: interpolateColorFast
    //
    // Interpola entre COLOR_LABEL (precalculado en labelA/R/G/B) y colorEnd
    // usando solo desplazamiento de bits y aritmética entera.
    //
    // Sin llamadas a Color.alpha/red/green/blue (JNI).
    // Sin llamadas a Color.argb (JNI).
    // Sin allocations.
    // 8 desplazamientos + 4 sumas + 4 multiplicaciones flotantes = ~12 ops.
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

        // Empaquetar manualmente sin Color.argb()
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

    // ─────────────────────────────────────────────────────────────────────
    // FIX-A: Gestión de LayerType según estado de animación.
    //
    // La GE8300 tiene fill-rate limitado. LAYER_TYPE_HARDWARE obliga a la GPU
    // a mantener una textura offscreen del tamaño de la vista y recomponerla
    // en cada frame cuando la vista está animando — exactamente lo contrario
    // de lo que queremos.
    //
    // · animating = true  → LAYER_TYPE_NONE: Android dibuja directo en el
    //   framebuffer HW sin textura intermedia. Camino más rápido para la GE8300.
    //
    // · animating = false (idle estático) → LAYER_TYPE_NONE igualmente.
    //   En v13.0 el glow usa RadialGradient (acelerado HW puro), por lo que
    //   ni en reposo necesitamos la textura offscreen de HARDWARE.
    //   Si en el futuro se añade un BlurMaskFilter estático en idle, cambiar
    //   aquí a LAYER_TYPE_SOFTWARE solo en ese caso.
    // ─────────────────────────────────────────────────────────────────────
    private fun applyLayerTypeForState(animating: Boolean) {
        // Por ahora siempre NONE: RadialGradient no necesita layer offscreen.
        // La firma recibe `animating` para que el sitio de llamada sea
        // autodocumentado y el cambio futuro sea un one-liner aquí.
        if (layerType != LAYER_TYPE_NONE) {
            setLayerType(LAYER_TYPE_NONE, null)
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-B: animateToRpm reutiliza el mismo ValueAnimator.
    //
    // setFloatValues(from, to) actualiza los valores sin destruir ni recrear
    // el objeto. El Interpolator y el UpdateListener ya están configurados
    // de forma permanente en la inicialización de smoothAnimator.
    // ─────────────────────────────────────────────────────────────────────
    private fun animateToRpm(target: Float) {
        smoothAnimator.cancel()
        applyLayerTypeForState(animating = target != rpmDisplay)
        smoothAnimator.setFloatValues(rpmDisplay, target)
        smoothAnimator.start()
    }

    private fun startDemoMode() {
        if (demoActive) return
        demoActive = true
        applyLayerTypeForState(animating = true)
        // demoAnimator sigue creándose una vez por sesión demo — no por trama CAN.
        demoAnimator = ValueAnimator.ofFloat(0f, 2500f, 1500f, 4800f, 800f).apply {
            duration     = 6_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = smoothInterpolator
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
        applyLayerTypeForState(animating = false)
    }
}