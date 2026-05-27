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

/**
 * AnimatedGradientView — AC8257 / GE8300 / Android 9
 *
 * Vista de fondo animado con gradiente radial en movimiento orbital.
 * Diseñada para mínimo coste CPU/GPU en hardware automotriz de gama baja.
 *
 **/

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

    // ── Tabla trigonométrica — inmutable después de init{} ────────────────

    // Confinada al Main thread: solo el ValueAnimator callback (Main) escribe
    // indiceAngulo, y solo onDraw() (también Main) lo lee. Sin sincronización.
    private var indiceAngulo = 0

    private val sinTable: FloatArray
    private val cosTable: FloatArray

    companion object {
        // 72 pasos = resolución de 5°/paso — suficiente para un fondo suave.
        // A 20fps la vista completa el ciclo en 20s. Aumentar a 360 no mejora
        // la percepción visual pero triplicaría el tamaño de tabla.
        private const val PASOS_TABLA  = 72
        private const val THROTTLE_MS  = 50L    // ~20fps máximo para este view
        private const val DURACION_MS  = 20_000L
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

    // FIX C: flag de estado gestionado ÚNICAMENTE por los helpers privados
    // setAnimadorActivo(true/false). Nunca se modifica directamente.
    private var animadorActivo = false

    private var ultimoFrameTime = 0L

    // ── init{} ────────────────────────────────────────────────────────────

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO

        // Inicializar arrays de colores aquí para garantizar que los campos
        // colorPrincipal / colorFondo ya tienen sus valores iniciales.
        gradientColors = intArrayOf(colorPrincipal, colorFondo, Color.BLACK)

        // Precalcular tabla trigonométrica — una sola vez, inmutable.
        sinTable = FloatArray(PASOS_TABLA)
        cosTable = FloatArray(PASOS_TABLA)
        val pasosRad = 2.0 * Math.PI / PASOS_TABLA
        for (i in 0 until PASOS_TABLA) {
            val rad = i * pasosRad
            sinTable[i] = Math.sin(rad).toFloat()
            cosTable[i] = Math.cos(rad).toFloat()
        }
    }

    // ── API pública ───────────────────────────────────────────────────────

    /**
     * Actualiza los colores del degradado.
     * Si el animador está activo, el próximo tick (<= 50ms) recogerá el
     * shader nuevo sin necesidad de invalidate() extra.
     * Si está pausado, fuerza un redibujado inmediato para que el cambio
     * sea visible aunque no haya animación en curso.
     */
    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return
        colorPrincipal       = colorVibrante
        colorFondo           = colorOscuro
        gradientColors[0]    = colorPrincipal
        gradientColors[1]    = colorFondo
        shaderSucio          = true
        // FIX B: invalidate() solo si el animador NO va a redibujar pronto.
        if (!animadorActivo) invalidate()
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
        radio   = maxOf(anchura, altura) * 0.9f

        // FIX A: precalcular centro y amplitudes para onDraw().
        cx0  = anchura / 2f
        cy0  = altura  / 2f
        oscX = anchura / 2.5f
        oscY = altura  / 3.0f

        shaderSucio = true
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        // Guard: sin tamaño no hay nada que dibujar y buildShader() con
        // radio=0 crearía un RadialGradient inválido.
        if (anchura == 0f || altura == 0f) return

        if (shaderSucio) buildShader()

        // FIX A: cero divisiones float — cx0/cy0/oscX/oscY ya están calculados.
        // Solo dos sumas y dos accesos a array por frame.
        val idx = indiceAngulo
        val cx  = cx0 + cosTable[idx] * oscX
        val cy  = cy0 + sinTable[idx] * oscY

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

        // ofInt evita el boxing Float→Object que ofFloat genera en cada
        // callback del updateListener — relevante a 20fps durante largas sesiones.
        animator = ValueAnimator.ofInt(0, PASOS_TABLA - 1).apply {
            duration     = DURACION_MS
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                // FIX C: si pause() no fue instantáneo, el listener puede
                // dispararse un frame más. El flag lo filtra sin coste.
                if (!animadorActivo) return@addUpdateListener

                // Throttle: ceder GPU al mapa y otros componentes.
                val ahora = android.os.SystemClock.uptimeMillis()
                if (ahora - ultimoFrameTime < THROTTLE_MS) return@addUpdateListener
                ultimoFrameTime = ahora

                indiceAngulo = anim.animatedValue as Int
                invalidate()
            }
            start()
        }
        // El animador arranca activo — onWindowVisibilityChanged lo pausará
        // si la ventana no es visible en el momento del attach.
        setAnimadorActivo(true)
    }
}