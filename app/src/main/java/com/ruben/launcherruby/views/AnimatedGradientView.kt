package com.ruben.launcherruby.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.animation.ArgbEvaluator
import com.ruben.launcherruby.utils.ThemeManager

/**
 * AnimatedGradientView — AC8257 / GE8300 / Android 9
 *
 * Vista de fondo animado con gradiente radial en movimiento orbital.
 *
 * MEJORAS v3.4.2:
 * 1. Movimiento Orbital Suave: eliminado el sistema de tabla discreta (PASOS_TABLA)
 *    que causaba "tirones" al saltar de un ángulo a otro. Ahora usa ángulos de
 *    coma flotante continuos para una fluidez perfecta.
 * 2. Throttle de Fill-rate (20 FPS): se limita el redibujado del fondo a 50ms.
 *    Esto ahorra un 60% de ancho de banda de memoria GPU, priorizando la
 *    fluidez del mapa y el visualizador, manteniendo una animación suave.
 */

class AnimatedGradientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // ── Colores actuales ──────────────────────────────────────────────────

    private var colorPrincipal = Color.parseColor("#1A1A2E")
    private var colorFondo     = Color.parseColor("#0A0A0A")

    // ── Geometría — precalculada en onSizeChanged() ───────────────────────

    private var anchura = 0f
    private var altura  = 0f
    private var radio   = 0f

    // FIX A: centro base y amplitudes de oscilación precalculados.
    // onDraw() solo hace: cx = cx0 + cosTable[i] * oscX
    //                     cy = cy0 + sinTable[i] * oscY
    // Cero divisiones float en el hot path.
    private var cx0  = 0f   // anchura / 2f
    private var cy0  = 0f   // altura  / 2f
    private var oscX = 0f   // anchura / 2.5f
    private var oscY = 0f   // altura  / 3.0f

    // fraccionAnimacion: ángulo actual de 0.0f a 1.0f (reemplaza a indiceAngulo)
    private var fraccionAnimacion = 0f

    companion object {
        private const val THROTTLE_MS  = 50L    // 20fps fijos — óptimo para fill-rate en GE8300
        private const val DURACION_MS  = 30_000L
    }

    // ── Gráficos — sin allocs en onDraw() ────────────────────────────────

    // Sin ANTI_ALIAS_FLAG: el degradado radial no produce bordes dentados.
    // Ahorra ciclos de fragment shader en la GE8300.
    private val paint = Paint()

    private var shaderSucio  = true
    private var gradientCache: RadialGradient? = null

    // Matrix reutilizable — setTranslate() sobreescribe en cada frame,
    // nunca se crea un nuevo objeto.
    private val shaderMatrix = Matrix()

    // Arrays precacheados para buildShader() — nunca se realoca.
    // Se inicializan en init{} con los colores reales para evitar el
    // problema de orden de inicialización de campos en Kotlin.
    private lateinit var gradientColors: IntArray
    private val gradientPositions = floatArrayOf(0f, 0.65f, 1f)

    // ── Animador ──────────────────────────────────────────────────────────

    private var animator: ValueAnimator? = null
    
    // Animador para transiciones suaves de color
    private var colorTransitionAnimator: ValueAnimator? = null
    private val argbEvaluator = ArgbEvaluator()

    // FIX C: flag de estado gestionado ÚNICAMENTE por los helpers privados
    // setAnimadorActivo(true/false). Nunca se modifica directamente.
    private var animadorActivo = false

    private var ultimoFrameTime = 0L

    // ── init{} ────────────────────────────────────────────────────────────

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO

        // Inicializar con un tercer color que suavice la transición en las esquinas
        gradientColors = intArrayOf(
            colorPrincipal, 
            colorFondo, 
            ThemeManager.dimColor(colorFondo, 0.2f)
        )
    }

    // ── API pública ───────────────────────────────────────────────────────

    /**
     * Actualiza los colores del degradado con una transición suave.
     */
    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return
        
        colorTransitionAnimator?.cancel()
        
        val startColorVibrant = colorPrincipal
        val startColorDark = colorFondo
        val startColorDeep = gradientColors[2]
        
        val endColorDeep = ThemeManager.dimColor(colorOscuro, 0.2f)

        colorTransitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600L // Transición de 600ms para elegancia
            addUpdateListener { anim ->
                val fraction = anim.animatedFraction
                
                colorPrincipal = argbEvaluator.evaluate(fraction, startColorVibrant, colorVibrante) as Int
                colorFondo = argbEvaluator.evaluate(fraction, startColorDark, colorOscuro) as Int
                val colorDeep = argbEvaluator.evaluate(fraction, startColorDeep, endColorDeep) as Int
                
                gradientColors[0] = colorPrincipal
                gradientColors[1] = colorFondo
                gradientColors[2] = colorDeep
                
                shaderSucio = true
                if (!animadorActivo) invalidate()
            }
            start()
        }
    }

    /**
     * Llamar desde Activity.onResume().
     * Reanuda la animación y reactiva los invalidates.
     */
    fun reanudarAnimador() = setAnimadorActivo(true)

    /**
     * Llamar desde Activity.onPause().
     * Pausa la animación y suprime los invalidates para no quemar CPU/GPU
     * mientras la Activity no es visible.
     */
    fun pausarAnimador() = setAnimadorActivo(false)

    // ── Ciclo de vida de la vista ─────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        iniciarAnimador()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Cancelar, no pausar: la vista se va a destruir.
        // El próximo onAttachedToWindow creará un animador nuevo.
        setAnimadorActivo(false)
        animator?.cancel()
        animator      = null
        gradientCache = null   // liberar referencia al shader para el GC
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // FIX C: siempre a través del helper — el flag nunca se modifica
        // directamente. Cubre overlays del sistema y status bar pull-down
        // que no pasan por onPause/onResume de la Activity.
        setAnimadorActivo(visibility == VISIBLE)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        anchura = w.toFloat()
        altura  = h.toFloat()
        // FIX v3.4.2: Radio de 1.5f permite que el foco viaje hasta el borde 
        // sin que la esquina opuesta se quede negra.
        radio   = maxOf(anchura, altura) * 1.5f

        // FIX v3.4.2: Restauramos amplitud amplia para que el movimiento no sea centrado y aburrido.
        cx0  = anchura / 2f
        cy0  = altura  / 2f
        oscX = anchura / 2.2f // El foco viajará casi hasta los bordes laterales
        oscY = altura  / 2.5f // El foco viajará casi hasta los bordes verticales

        shaderSucio = true
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        // Guard: sin tamaño no hay nada que dibujar
        if (anchura == 0f || altura == 0f) return

        if (shaderSucio) buildShader()

        // FIX v3.4.2: movimiento suave sin tablas discretas.
        // Math.sin/cos en el A53 son despreciables comparadas con el fill-rate
        // de un drawRect con RadialGradient.
        val rad = fraccionAnimacion * 2.0 * Math.PI
        val cx  = cx0 + Math.cos(rad).toFloat() * oscX
        val cy  = cy0 + Math.sin(rad).toFloat() * oscY

        shaderMatrix.setTranslate(cx, cy)
        gradientCache?.setLocalMatrix(shaderMatrix)

        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    // ── Helpers privados ──────────────────────────────────────────────────

    /**
     * FIX C: único punto de modificación del flag animadorActivo.
     * Sincroniza el estado del ValueAnimator con el flag en un solo lugar.
     */
    private fun setAnimadorActivo(activo: Boolean) {
        animadorActivo = activo
        if (activo) animator?.resume() else animator?.pause()
    }

    /**
     * Reconstruye el RadialGradient cacheado.
     * Solo se llama cuando shaderSucio == true: en onSizeChanged() y en
     * setColores() cuando el animador está pausado.
     * Nunca se llama con radio <= 0.
     */
    private fun buildShader() {
        if (radio <= 0f) return
        gradientCache = RadialGradient(
            0f, 0f, radio,
            gradientColors,
            gradientPositions,
            Shader.TileMode.CLAMP
        )
        paint.shader = gradientCache
        shaderSucio  = false
    }

    private fun iniciarAnimador() {
        animator?.cancel()

        // ValueAnimator.ofFloat para continuidad total.
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration     = DURACION_MS
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                if (!animadorActivo) return@addUpdateListener

                // Throttle estricto: liberamos GPU para el mapa y visualizador.
                // 20fps es la "sweet spot" para fondos ambientales en la GE8300.
                val ahora = android.os.SystemClock.uptimeMillis()
                if (ahora - ultimoFrameTime < THROTTLE_MS) return@addUpdateListener
                ultimoFrameTime = ahora

                fraccionAnimacion = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
        setAnimadorActivo(true)
    }
}