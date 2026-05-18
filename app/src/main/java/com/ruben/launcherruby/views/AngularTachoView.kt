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
 * AngularTachoView v10.0 — True Audi RS-Leistung
 *
 * Mejoras v10:
 * - Handler eliminado; demo se lanza con postDelayed() de la propia View.
 * - Lógica de color centralizada en barColor(rpm) → sin duplicados.
 * - Suavizado movido a un ValueAnimator dedicado (no contamina onDraw).
 * - pathMeasure secundario para la zona roja (evita conflictos de estado).
 * - Colores como companion object (un solo parseColor por constante).
 * - LAYER_TYPE_SOFTWARE solo si el glow está activo.
 */
class AngularTachoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // ── Motor (C4 1.6 HDi) ───────────────────────────────────────────────
    private val MAX_RPM      = 5000f
    private val REDLINE_RPM  = 4000f
    private val YELLOW_RPM   = 3000f
    private val MAJOR_MARKS  = intArrayOf(1000, 2000, 3000, 4000, 5000)
    private val MINOR_MARKS  = intArrayOf(500, 1500, 2500, 3500, 4500)

    // ── Colores (una sola llamada parseColor por constante) ───────────────
    companion object {
        private val COLOR_TRACK      = Color.parseColor("#30FFFFFF")
        private val COLOR_WHITE      = Color.WHITE
        private val COLOR_RED_SOLID  = Color.parseColor("#E53935")
        private val COLOR_RED_ZONE   = Color.parseColor("#55E53935")
        private val COLOR_YELLOW     = Color.parseColor("#FFC107")
        private val COLOR_LABEL      = Color.parseColor("#AAFFFFFF")
        private val COLOR_SUB        = Color.parseColor("#88FFFFFF")
    }

    // ── Estado ───────────────────────────────────────────────────────────
    private var rpmTarget  = 0f
    private var rpmDisplay = 0f   // valor interpolado que ve onDraw

    // ── Paths ─────────────────────────────────────────────────────────────
    private val pathTrack    = Path()
    private val pathFill     = Path()
    private val pathRedZone  = Path()
    private val measureMain  = PathMeasure()  // para track + fill
    private val measureRed   = PathMeasure()  // exclusivo para la zona roja
    private val pos          = FloatArray(2)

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
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val paintRedZone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = COLOR_RED_ZONE
    }
    private val paintTick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
    private var demoActive      = false

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setRpm(rpm: Int) {
        val target = rpm.toFloat().coerceIn(0f, MAX_RPM)
        if (target == rpmTarget) return
        rpmTarget = target
        if (target > 0f) stopDemoMode()
        animateToRpm(target)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida de la View
    // ─────────────────────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // LAYER_TYPE_SOFTWARE necesario para BlurMaskFilter (glow)
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        // Arrancar demo solo si pasado 1.2 s aún no hay RPM real
        postDelayed({
            if (rpmTarget == 0f) startDemoMode()
        }, 1_200L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(null)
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
    // Geometría
    // ─────────────────────────────────────────────────────────────────────

    private fun buildGeometry(w: Int, h: Int) {
        val d = resources.displayMetrics.density

        // Grosores
        val sharpW = 3.5f * d
        val glowW  = 5.0f * d
        paintTrack.strokeWidth   = sharpW
        paintSharp.strokeWidth   = sharpW
        paintRedZone.strokeWidth = sharpW
        paintGlow.strokeWidth    = glowW
        paintGlow.maskFilter     = BlurMaskFilter(3f * d, BlurMaskFilter.Blur.NORMAL)
        paintTick.strokeWidth    = 2.5f * d

        // Texto
        paintNumber.typeface = tfBold
        paintNumber.textSize = 14f * d
        paintSub.typeface    = tfBold
        paintSub.textSize    = 9f  * d

        // Puntos estructurales (geometría Audi RS angular)
        val padX   = 20f * d
        val topM   = 40f * d
        val botM   = 20f * d
        val pt1x = padX;      val pt1y = h - botM
        val pt2x = w * 0.35f; val pt2y = topM
        val pt3x = w * 0.75f; val pt3y = topM
        val pt4x = w - padX;  val pt4y = topM + (30f * d)

        // Codos redondeados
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

        // Zona roja en su propio PathMeasure para no interferir con getPosTan
        pathRedZone.reset()
        measureMain.getSegment(totalLen * (REDLINE_RPM / MAX_RPM), totalLen, pathRedZone, true)
        measureRed.setPath(pathRedZone, false)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Dibujo
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        val totalLen = measureMain.length
        if (totalLen <= 0f) return
        val d = resources.displayMetrics.density

        val frac    = (rpmDisplay / MAX_RPM).coerceIn(0f, 1f)
        val fillLen = totalLen * frac
        val color   = barColor(rpmDisplay)

        // 1. Track base y zona roja semitransparente
        canvas.drawPath(pathTrack,   paintTrack)
        canvas.drawPath(pathRedZone, paintRedZone)

        // 2. Barra animada
        if (fillLen > 1f) {
            pathFill.reset()
            measureMain.getSegment(0f, fillLen, pathFill, true)

            paintGlow.color = color
            paintGlow.alpha = when {
                rpmDisplay >= REDLINE_RPM -> 150
                rpmDisplay >= YELLOW_RPM  -> 120
                else                      -> 90
            }
            canvas.drawPath(pathFill, paintGlow)

            paintSharp.color = color
            canvas.drawPath(pathFill, paintSharp)
        }

        // 3. Ticks menores
        paintTick.strokeWidth = 1.5f * d
        paintTick.color = COLOR_TRACK
        for (rpm in MINOR_MARKS) {
            measureMain.getPosTan(totalLen * rpm / MAX_RPM, pos, null)
            canvas.drawLine(pos[0], pos[1], pos[0], pos[1] - 4f * d, paintTick)
        }

        // 4. Ticks mayores y números
        paintTick.strokeWidth = 2.5f * d
        for (rpm in MAJOR_MARKS) {
            measureMain.getPosTan(totalLen * rpm / MAX_RPM, pos, null)
            val markColor = barColor(rpm.toFloat())
            paintTick.color    = if (rpm >= REDLINE_RPM) COLOR_RED_SOLID else COLOR_LABEL
            canvas.drawLine(pos[0], pos[1], pos[0], pos[1] - 7f * d, paintTick)
            paintNumber.color = markColor
            canvas.drawText((rpm / 1000).toString(), pos[0], pos[1] - 18f * d, paintNumber)
        }

        // 5. Subtítulo técnico
        canvas.drawText("1/min x 1000", width - 16f * d, height - 12f * d, paintSub)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────

    /** Color único por zona RPM — una sola fuente de verdad. */
    private fun barColor(rpm: Float): Int = when {
        rpm >= REDLINE_RPM -> COLOR_RED_SOLID
        rpm >= YELLOW_RPM  -> COLOR_YELLOW
        else               -> COLOR_WHITE
    }

    /** Anima suavemente rpmDisplay hacia [target]. */
    private fun animateToRpm(target: Float) {
        smoothAnimator?.cancel()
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
    }
}