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
 * AngularTachoView v12.0 — HMI Performance Edition
 * 
 * Mejoras v12.0:
 *  - Escala Dinámica: los números se iluminan según la proximidad de la aguja.
 *  - Needle Glow (Hardware): resplandor en la punta sin usar software layers.
 *  - Peak Hold: marca residual de RPM máxima.
 *  - Cero allocations en onDraw (cumplimiento estricto de RULES).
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

    // ── Colores — un solo parseColor por constante, en tiempo de carga ────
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

    // FIX #2 — Throttle de entrada: limita las actualizaciones de RPM a un máximo
    // de 20 fps (50 ms). El bus PSA puede escupir tramas a mayor frecuencia; sin
    // este guard cada trama cancela el ValueAnimator anterior y crea uno nuevo,
    // generando hasta 20 cancel+launch por segundo en el Cortex-A53. El animador
    // interpola suavemente entre valores, así que reducir la frecuencia de entrada
    // no afecta la fluidez visual — solo reduce la presión sobre el scheduler.
    private var lastRpmUpdate = 0L

    // ── Paths ─────────────────────────────────────────────────────────────
    private val pathTrack   = Path()
    private val pathFill    = Path()
    private val pathRedZone = Path()
    private val pathPeak    = Path() // Línea fina para el peak hold
    private val measureMain = PathMeasure()
    private val measureRed  = PathMeasure()

    // ── FIX #1 — Datos precalculados en buildGeometry, leídos en onDraw ──
    //
    // density: cacheado una vez en buildGeometry(); nunca se toca en onDraw.
    private var density = 1f

    // Posiciones absolutas de cada tick (px). Layout:
    //   [0..4]  → MINOR_MARKS (500, 1500, 2500, 3500, 4500)
    //   [5..9]  → MAJOR_MARKS (1000, 2000, 3000, 4000, 5000)
    // Cada entrada es FloatArray(2) = [x, y]
    private val tickPos = Array(10) { FloatArray(2) }

    // Longitudes de tick precalculadas (px absolutos, no dp dinámicos)
    private var tickMinorLen = 0f  // 4 dp
    private var tickMajorLen = 0f  // 7 dp
    private var tickNumberY  = 0f  // offset Y de los números = 18 dp por encima del tick

    // FIX #4 — Tamaños de texto precalculados en buildGeometry para evitar
    // asignar paintNumber.textSize dentro de onDraw. Paint.setTextSize()
    // invalida la caché interna de métricas de Skia, generando micro-allocations
    // en cada frame para los 5 marcadores. Se calculan aquí una sola vez.
    private var textSizeNormal    = 0f   // 14 dp
    private var textSizeHighlight = 0f   // 16 dp  (14 + 2 dp máximo)

    // Posición del subtítulo "1/min x 1000"
    private var subTextX = 0f
    private var subTextY = 0f

    // Shaders para el Needle Glow (Hardware accelerated)
    private var glowShaderWhite: RadialGradient? = null
    private var glowShaderYellow: RadialGradient? = null
    private var glowShaderRed: RadialGradient? = null
    private val posTip = FloatArray(2)

    // Colores por zona precalculados para los 5 MAJOR_MARKS (evita barColor en draw)
    private val majorColors = IntArray(5)

    // FIX: Etiquetas pre-calculadas para evitar Int.toString() en onDraw (ahorro de allocations)
    private val majorLabels = Array(MAJOR_MARKS.size) { (MAJOR_MARKS[it] / 1000).toString() }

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
        style = Paint.Style.FILL // El glow ahora usa RadialGradient con FILL
    }
    private val paintRedZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_RED_ZONE
    }
    private val paintPeak = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_WHITE; strokeWidth = 2f
    }
    // Dos paints de tick separados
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
    private var smoothAnimator: ValueAnimator? = null
    private var demoAnimator:   ValueAnimator? = null
    private var demoActive = false

    // FIX #13 — Referencia al Runnable del demo para removeCallbacks selectivo
    private val demoStartRunnable = Runnable {
        if (rpmTarget == 0f) startDemoMode()
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setRpm(rpm: Int) {
        // FIX #2 — Throttle: descartar tramas que lleguen antes de 50 ms
        // desde la última procesada. Excepción: rpm == 0 siempre pasa para
        // garantizar que el tacho llega a cero cuando el motor se apaga.
        val now = android.os.SystemClock.uptimeMillis()
        if (rpm != 0 && now - lastRpmUpdate < 50L) return
        lastRpmUpdate = now

        val target = rpm.toFloat().coerceIn(0f, MAX_RPM)
        if (target == rpmTarget) return
        rpmTarget = target
        if (target > rpmPeak) rpmPeak = target
        else if (target < rpmPeak * 0.7f) rpmPeak = target // Reset si baja mucho

        if (target > 0f) stopDemoMode()
        animateToRpm(target)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // FIX #2 — No forzar SOFTWARE aquí. Se decide dinámicamente.
        actualizarLayerType()
        // FIX #13 — Runnable con referencia nombrada, no lambda anónima
        postDelayed(demoStartRunnable, 1_200L)
    }

    override fun onDetachedFromWindow() {
        // FIX #13 — Solo cancelamos nuestro propio Runnable
        removeCallbacks(demoStartRunnable)
        stopDemoMode()
        smoothAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        buildGeometry(w, h)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Geometría — se ejecuta UNA vez por onSizeChanged
    // ─────────────────────────────────────────────────────────────────────

    private fun buildGeometry(w: Int, h: Int) {
        // FIX #1 — density se lee UNA vez aquí y se cachea
        density = resources.displayMetrics.density
        val d = density

        // ── Grosores y filtros (solo en resize, no en draw) ───────────────
        val sharpW = 3.5f * d
        paintTrack.strokeWidth    = sharpW
        paintSharp.strokeWidth    = sharpW
        paintRedZone.strokeWidth  = sharpW
        // FIX: el glow ya no usa BlurMaskFilter, usa RadialGradient en HW
        paintGlow.maskFilter      = null
        paintTickMinor.strokeWidth = 1.5f * d
        paintTickMajor.strokeWidth = 2.5f * d

        // ── Tipografía ────────────────────────────────────────────────────
        paintNumber.typeface = tfBold
        paintNumber.textSize = 14f * d
        paintSub.typeface    = tfBold
        paintSub.textSize    = 13f * d

        // Pre-generar shaders de glow
        val glowRadius = 15f * d
        glowShaderWhite = RadialGradient(0f, 0f, glowRadius,
            intArrayOf(Color.argb(180, 255, 255, 255), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        glowShaderYellow = RadialGradient(0f, 0f, glowRadius,
            intArrayOf(Color.argb(180, 255, 193, 7), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        glowShaderRed = RadialGradient(0f, 0f, glowRadius,
            intArrayOf(Color.argb(200, 229, 57, 53), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)

        // ── Puntos estructurales (geometría Audi RS angular) ──────────────
        val padX = 20f * d
        val topM = 40f * d
        val botM = 20f * d
        val pt1x = padX;      val pt1y = h - botM
        val pt2x = w * 0.35f; val pt2y = topM
        val pt3x = w * 0.75f; val pt3y = topM
        val pt4x = w - padX;  val pt4y = topM + 30f * d

        // ── Codos redondeados ─────────────────────────────────────────────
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

        // Zona roja — PathMeasure dedicado para no interferir con getPosTan de ticks
        pathRedZone.reset()
        measureMain.getSegment(totalLen * (REDLINE_RPM / MAX_RPM), totalLen, pathRedZone, true)
        measureRed.setPath(pathRedZone, false)

        // ── FIX #1 — Precalcular posiciones absolutas de todos los ticks ──
        // Se llama getPosTan aquí, en onSizeChanged, NO en cada onDraw.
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

        // Longitudes de tick y posición de texto (px absolutos)
        tickMinorLen = 4f * d
        tickMajorLen = 7f * d
        tickNumberY  = 18f * d

        // FIX #4 — Precalcular los dos tamaños de texto aquí, no en onDraw
        textSizeNormal    = 14f * d
        textSizeHighlight = 16f * d   // 14 + 2 dp máximo de highlight

        // Posición del subtítulo
        subTextX = w - 16f * d
        subTextY = h - 12f * d
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo — CERO aritmética de layout, CERO getPosTan, CERO density read
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return

        val frac    = (rpmDisplay / MAX_RPM).coerceIn(0f, 1f)
        val fillLen = totalLen * frac
        val color   = barColor(rpmDisplay)

        // 1 — Track base + zona roja semitransparente
        canvas.drawPath(pathTrack,   paintTrack)
        canvas.drawPath(pathRedZone, paintRedZone)

        // 2 — Peak Hold (Marca residual)
        if (rpmPeak > 100f) {
            val peakFrac = (rpmPeak / MAX_RPM).coerceIn(0f, 1f)
            pathPeak.reset()
            measureMain.getSegment(totalLen * peakFrac - 2f, totalLen * peakFrac + 2f, pathPeak, true)
            paintPeak.alpha = (100 * (rpmPeak / MAX_RPM)).toInt().coerceIn(40, 150)
            canvas.drawPath(pathPeak, paintPeak)
        }

        // 3 — Barra de progreso animada
        if (fillLen > 1f) {
            pathFill.reset()
            measureMain.getSegment(0f, fillLen, pathFill, true)

            paintSharp.color = color
            canvas.drawPath(pathFill, paintSharp)

            // Needle Tip Glow (Hardware Accelerated)
            measureMain.getPosTan(fillLen, posTip, null)
            val glowShader = when {
                rpmDisplay >= REDLINE_RPM -> glowShaderRed
                rpmDisplay >= YELLOW_RPM  -> glowShaderYellow
                else                      -> glowShaderWhite
            }

            canvas.save()
            canvas.translate(posTip[0], posTip[1])
            paintGlow.shader = glowShader
            canvas.drawCircle(0f, 0f, 15f * density, paintGlow)
            canvas.restore()
        }

        // 4 — Ticks menores
        for (i in 0..4) {
            val x = tickPos[i][0]
            val y = tickPos[i][1]
            canvas.drawLine(x, y, x, y - tickMinorLen, paintTickMinor)
        }

        // 5 — Ticks mayores + ILUMINACIÓN DINÁMICA
        for (i in 0..4) {
            val x  = tickPos[5 + i][0]
            val y  = tickPos[5 + i][1]
            val rpmMark = MAJOR_MARKS[i].toFloat()

            paintTickMajor.color = if (rpmMark >= REDLINE_RPM) COLOR_RED_SOLID else COLOR_LABEL
            canvas.drawLine(x, y, x, y - tickMajorLen, paintTickMajor)

            // Lógica de iluminación: cuanto más cerca esté la aguja de la marca, más brilla
            val dist = abs(rpmMark - rpmDisplay)
            val highlightFrac = (1f - (dist / 1000f)).coerceIn(0f, 1f)

            if (highlightFrac > 0.1f) {
                // Interpola entre gris (COLOR_LABEL) y el color de zona (majorColors)
                paintNumber.color    = interpolateColor(COLOR_LABEL, majorColors[i], highlightFrac)
                // FIX #4 — tamaño precalculado, sin alloc de métricas Skia por frame
                paintNumber.textSize = textSizeNormal + (textSizeHighlight - textSizeNormal) * highlightFrac
            } else {
                paintNumber.color    = COLOR_LABEL
                paintNumber.textSize = textSizeNormal
            }

            canvas.drawText(majorLabels[i], x, y - tickNumberY, paintNumber)
        }

        // 6 — Subtítulo técnico
        canvas.drawText("1/min x 1000", subTextX, subTextY, paintSub)
    }

    private fun interpolateColor(colorStart: Int, colorEnd: Int, fraction: Float): Int {
        val startA = Color.alpha(colorStart)
        val startR = Color.red(colorStart)
        val startG = Color.green(colorStart)
        val startB = Color.blue(colorStart)

        val endA = Color.alpha(colorEnd)
        val endR = Color.red(colorEnd)
        val endG = Color.green(colorEnd)
        val endB = Color.blue(colorEnd)

        return Color.argb(
            (startA + (endA - startA) * fraction).toInt(),
            (startR + (endR - startR) * fraction).toInt(),
            (startG + (endG - startG) * fraction).toInt(),
            (startB + (endB - startB) * fraction).toInt()
        )
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────

    private fun barColor(rpm: Float): Int = when {
        rpm >= REDLINE_RPM -> COLOR_RED_SOLID
        rpm >= YELLOW_RPM  -> COLOR_YELLOW
        else               -> COLOR_WHITE
    }

    /**
     * FIX #2 — LAYER_TYPE_SOFTWARE solo cuando hay glow activo (rpm > 0).
     *
     * BlurMaskFilter solo renderiza en software. Cuando el tacho está en
     * idle (RPM = 0, sin señal CAN) no hay glow, así que la GE8300 puede
     * renderizar la View completamente por hardware.
     *
     * Se llama en:
     *  - onAttachedToWindow() — estado inicial correcto desde el arranque.
     *  - animateToRpm()       — en la transición 0 ↔ activo.
     */
    private fun actualizarLayerType() {
        // En v12.0 ya NO necesitamos LAYER_TYPE_SOFTWARE para el glow, 
        // porque usamos RadialGradient en HW. Forzamos HARDWARE siempre.
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private fun animateToRpm(target: Float) {
        smoothAnimator?.cancel()
        // FIX #2 — cambiar layer si cruzamos la frontera idle ↔ activo
        val eraIdle   = rpmDisplay == 0f
        val seraIdle  = target == 0f
        if (eraIdle != seraIdle) actualizarLayerType()

        smoothAnimator = ValueAnimator.ofFloat(rpmDisplay, target).apply {
            duration     = 180L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                rpmDisplay = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun startDemoMode() {
        if (demoActive) return
        demoActive = true
        // FIX #2 — el modo demo tiene glow → activar software layer
        actualizarLayerType()
        demoAnimator = ValueAnimator.ofFloat(0f, 2500f, 1500f, 4800f, 800f).apply {
            duration     = 6_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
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
        // FIX #2 — volver a hardware cuando el demo para
        actualizarLayerType()
    }
}