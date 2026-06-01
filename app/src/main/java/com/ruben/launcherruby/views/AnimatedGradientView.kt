package com.ruben.launcherruby.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.ruben.launcherruby.utils.ThemeManager

/**
 * AnimatedGradientView v5.2 — No-Shader-OnDraw + Low-GPU Edition
 *
 * Correcciones v5.1 sobre v5.0:
 *
 *  FIX-J  (BUG-AGV-3) gradientCache!! en onDraw() podía lanzar NPE si
 *         buildShader() retornaba antes de asignar gradientCache (por guard
 *         `if (radio <= 0f) return`). Aunque onDraw() tiene guard propio
 *         `if (anchura == 0f || altura == 0f) return`, es teóricamente posible
 *         llegar al bloque matrizSucia con radio==0 si onSizeChanged recibió
 *         dimensiones válidas pero radio no se recalculó correctamente, o si
 *         un segundo onSizeChanged(0,0,...) no fue seguido de onDraw inmediato.
 *         Un NPE en el render thread de una HU con Android 9 puede reiniciar
 *         la aplicación sin mensaje de error visible.
 *         Fix: sustituir el !! por una comprobación explícita. Si gradientCache
 *         es null tras buildShader() (radio inválido), el bloque matrizSucia
 *         se salta completamente. No se introduce ninguna allocation ni branch
 *         en el path caliente cuando gradientCache es válido.
 *
 *         Análisis de efecto secundario: si matrizSucia==true y buildShader()
 *         falla, matrizSucia se mantiene en true para el siguiente frame, en
 *         el que si las dimensiones ya son válidas buildShader() tendrá éxito
 *         y setLocalMatrix se aplicará correctamente. Sin regresión.
 *
 *  FIX-K  (BUG-AGV-4) lerpColor() no hacía coerce de los canales interpolados.
 *         Con LinearInterpolator los canales siempre caen en [0,255] porque
 *         fraction ∈ [0.0, 1.0]. Sin embargo, si en el futuro se sustituyera
 *         el interpolador por uno con overshoot (bounce, anticipate, etc.),
 *         fraction saldría del rango y los canales producirían colores inválidos
 *         con artefactos visuales en la GE8300. El coerce tiene coste cero en
 *         el caso nominal (min/max eliminados por el compilador cuando el rango
 *         ya es garantizado), y protege cualquier cambio futuro de interpolador.
 *         Fix: `.coerceIn(0, 255)` en cada canal de lerpColor().
 *
 * Mantenidas todas las correcciones de v5.0 (FIX-A..I).
 */
class AnimatedGradientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var colorPrincipal = Color.parseColor("#1A1A2E")
    private var colorFondo     = Color.parseColor("#0A0A0A")

    // Geometría precalculada en onSizeChanged
    private var anchura = 0f
    private var altura  = 0f
    private var radio   = 0f
    private var cx0     = 0f
    private var cy0     = 0f
    private var oscX    = 0f
    private var oscY    = 0f

    // ── LOOKUP TABLE TRIGONOMÉTRICA ──────────────────────────────────────
    // FIX-D (v5.0): TABLE_SIZE como const val en companion → inlineado por el compilador.
    companion object {
        private const val TABLE_SIZE   = 360
        private const val THROTTLE_MS  = 100L      // ~10 FPS: fondo decorativo, menor carga GPU
        private const val DURACION_MS  = 30_000L
    }

    private val sinTable = FloatArray(TABLE_SIZE)
    private val cosTable = FloatArray(TABLE_SIZE)

    // FIX-E (v5.0): fraccionAnimacion eliminada. indiceTabla se calcula directamente.
    private var indiceTabla  = 0
    private var matrizSucia  = true   // FIX-F (v5.0): dirty-flag para setLocalMatrix

    private val paint        = Paint()
    private var shaderSucio  = true
    private var gradientCache: RadialGradient? = null
    private val shaderMatrix = Matrix()

    private lateinit var gradientColors: IntArray
    private val gradientPositions = floatArrayOf(0f, 0.65f, 1f)

    // FIX-H (v5.0): LinearInterpolator como campo de clase, no recreado en iniciarAnimador()
    private val linearInterpolator = LinearInterpolator()

    private var animator: ValueAnimator? = null
    private var animadorActivo  = false
    private var ultimoFrameTime = 0L

    // ── Transición de color ──────────────────────────────────────────────
    // FIX-B (v5.0): campos para reutilizar el animador de transición
    private var transStartVibrant = 0
    private var transStartDark    = 0
    private var transStartDeep    = 0
    private var transEndVibrant   = 0
    private var transEndDark      = 0
    private var transEndDeep      = 0

    // FIX-B (v5.0): colorTransitionAnimator como campo de clase, reutilizado con setFloatValues()
    private val colorTransitionAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 600L
        addUpdateListener { anim ->
            val f = anim.animatedFraction
            // FIX-A (v5.0): interpolación ARGB manual — cero allocations (sin ArgbEvaluator/boxing)
            colorPrincipal    = lerpColor(transStartVibrant, transEndVibrant, f)
            colorFondo        = lerpColor(transStartDark,    transEndDark,    f)
            val colorDeep     = lerpColor(transStartDeep,    transEndDeep,    f)

            gradientColors[0] = colorPrincipal
            gradientColors[1] = colorFondo
            gradientColors[2] = colorDeep

            shaderSucio = true
            buildShader()
            if (!animadorActivo) postInvalidateOnAnimation()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO

        // Pre-calcular tablas trigonométricas (solo en init, nunca en onDraw)
        for (i in 0 until TABLE_SIZE) {
            val rad = Math.toRadians(i.toDouble())
            sinTable[i] = Math.sin(rad).toFloat()
            cosTable[i] = Math.cos(rad).toFloat()
        }

        gradientColors = intArrayOf(
            colorPrincipal,
            colorFondo,
            ThemeManager.dimColor(colorFondo, 0.2f)
        )
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return

        // FIX-L (v5.2): sin transición animada de shader.
        // La versión anterior reconstruía un RadialGradient durante 600ms de transición.
        // En una GE8300 es mejor aplicar el tema de golpe: cero churn de shaders.
        colorTransitionAnimator.cancel()
        colorPrincipal = colorVibrante
        colorFondo     = colorOscuro
        gradientColors[0] = colorPrincipal
        gradientColors[1] = colorFondo
        gradientColors[2] = ThemeManager.dimColor(colorOscuro, 0.2f)
        shaderSucio = true
        buildShader()
        postInvalidateOnAnimation()
    }

    fun reanudarAnimador() = setAnimadorActivo(true)
    fun pausarAnimador()   = setAnimadorActivo(false)

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        shaderSucio = true
        buildShader()
        iniciarAnimador()
    }

    // FIX-C (v5.0): cancelar colorTransitionAnimator en onDetachedFromWindow
    override fun onDetachedFromWindow() {
        setAnimadorActivo(false)
        animator?.cancel()
        animator = null
        colorTransitionAnimator.cancel()
        gradientCache = null
        paint.shader = null
        super.onDetachedFromWindow()
    }

    // FIX-I (v5.0): pausar colorTransitionAnimator también cuando la ventana se oculta
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val visible = visibility == VISIBLE
        setAnimadorActivo(visible)
        if (!visible) colorTransitionAnimator.pause()
        else if (colorTransitionAnimator.isPaused) colorTransitionAnimator.resume()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        anchura = w.toFloat()
        altura  = h.toFloat()
        radio   = maxOf(anchura, altura) * 1.5f
        cx0     = anchura / 2f
        cy0     = altura  / 2f
        oscX    = anchura / 2.2f
        oscY    = altura  / 2.5f
        shaderSucio = true
        matrizSucia = true   // FIX-F (v5.0): geometría nueva → matriz inválida
        buildShader()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Render
    // ─────────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        if (anchura == 0f || altura == 0f) return
        if (gradientCache == null) {
            canvas.drawColor(colorFondo)
            return
        }

        // FIX-J (v5.1): sustituir gradientCache!! por comprobación segura.
        // buildShader() puede retornar sin asignar gradientCache si radio <= 0f.
        // En ese caso se omite setLocalMatrix para este frame; matrizSucia se
        // mantiene en true y se reintentará cuando buildShader() tenga éxito.
        // El operador !! original podía lanzar NPE en el render thread si
        // onSizeChanged producía radio=0 sin pasar por onDraw intermedio.
        if (matrizSucia) {
            val shader = gradientCache
            if (shader != null) {
                val cx = cx0 + cosTable[indiceTabla] * oscX
                val cy = cy0 + sinTable[indiceTabla] * oscY
                shaderMatrix.setTranslate(cx, cy)
                shader.setLocalMatrix(shaderMatrix)   // referencia directa, sin null-check inline
                matrizSucia = false
            }
            // Si shader==null: matrizSucia permanece true → reintento en el próximo frame.
        }

        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers privados
    // ─────────────────────────────────────────────────────────────────────

    private fun setAnimadorActivo(activo: Boolean) {
        animadorActivo = activo
        if (activo) animator?.resume() else animator?.pause()
    }

    private fun buildShader() {
        if (radio <= 0f) return
        gradientCache = RadialGradient(
            0f, 0f, radio,
            gradientColors, gradientPositions,
            Shader.TileMode.CLAMP
        )
        paint.shader = gradientCache
        shaderSucio  = false
        matrizSucia  = true   // shader nuevo → matriz debe reaplicarse
    }

    private fun iniciarAnimador() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration     = DURACION_MS
            repeatCount  = ValueAnimator.INFINITE
            interpolator = linearInterpolator   // FIX-H (v5.0): campo de clase, no new instance
            addUpdateListener { anim ->
                if (!animadorActivo) return@addUpdateListener

                val ahora = android.os.SystemClock.uptimeMillis()
                if (ahora - ultimoFrameTime < THROTTLE_MS) return@addUpdateListener
                ultimoFrameTime = ahora

                // FIX-E (v5.0): sin variable fraccionAnimacion; índice calculado directamente
                val nuevaIndice = ((anim.animatedValue as Float) * (TABLE_SIZE - 1)).toInt()
                if (nuevaIndice != indiceTabla) {
                    indiceTabla = nuevaIndice
                    matrizSucia = true   // FIX-F (v5.0): solo marcar sucio si el índice cambió
                }

                postInvalidateOnAnimation()
            }
            start()
        }
        setAnimadorActivo(true)
    }

    // ─────────────────────────────────────────────────────────────────────
    // FIX-A (v5.0): interpolación ARGB manual sin ArgbEvaluator ni boxing.
    // FIX-K (v5.1): coerceIn(0, 255) en cada canal para proteger frente a
    //   interpoladores con overshoot que producirían fraction fuera de [0,1].
    //   Con LinearInterpolator el coerce es gratuito (nunca se activa).
    //   Coste extra: 4 comparaciones de Int por llamada, negligible en GE8300.
    // ─────────────────────────────────────────────────────────────────────
    private fun lerpColor(start: Int, end: Int, fraction: Float): Int {
        val sA = (start ushr 24) and 0xFF
        val sR = (start ushr 16) and 0xFF
        val sG = (start ushr  8) and 0xFF
        val sB =  start          and 0xFF

        val eA = (end ushr 24) and 0xFF
        val eR = (end ushr 16) and 0xFF
        val eG = (end ushr  8) and 0xFF
        val eB =  end          and 0xFF

        val a = (sA + (eA - sA) * fraction).toInt().coerceIn(0, 255)
        val r = (sR + (eR - sR) * fraction).toInt().coerceIn(0, 255)
        val g = (sG + (eG - sG) * fraction).toInt().coerceIn(0, 255)
        val b = (sB + (eB - sB) * fraction).toInt().coerceIn(0, 255)

        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}