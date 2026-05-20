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
import kotlin.math.cos
import kotlin.math.sin

/**
 * AnimatedGradientView v2.0 — AC8257 / PowerVR GE8300 optimizado
 *
 * FIX #3 — RadialGradient ya NO se instancia dentro de onDraw.
 *
 * Problema original:
 *   onDraw creaba un new RadialGradient() cada vez que el centro
 *   se movía más de 8 px (~30 veces/segundo a 30 fps). Cada instancia
 *   aloca un objeto Kotlin + un objeto nativo de Skia, generando
 *   presión de GC con micro-pausas de 2–5 ms en Android 9.
 *
 * Solución:
 *   - El RadialGradient se construye UNA sola vez en buildShader()
 *     con centro en el origen (0, 0).
 *   - En onDraw solo se actualiza una Matrix de traslación y se
 *     aplica al shader con setLocalMatrix(). Operación O(1), cero alloc.
 *   - buildShader() se invoca solo cuando cambian los colores
 *     (shaderSucio = true) o el tamaño de la vista (onSizeChanged).
 *   - Se eliminó centroMovido(): con la Matrix no hay umbral que gestionar.
 *   - Se eliminó ultimoCentroX / ultimoCentroY: ya no son necesarios.
 */
class AnimatedGradientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var colorPrincipal = Color.parseColor("#1A1A2E")
    private var colorFondo     = Color.parseColor("#0A0A0A")

    // shaderSucio = true → buildShader() en el próximo onDraw
    private var shaderSucio = true

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var anchura = 0f
    private var altura  = 0f
    private var radio   = 0f

    private var anguloActual = 0f

    // FIX #3 — Shader cacheado + Matrix reutilizable (cero alloc por frame)
    private var gradientCache: RadialGradient? = null
    private val shaderMatrix = Matrix()

    private var animator: ValueAnimator? = null
    private val MS_POR_FRAME = 33L  // ~30 fps

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // ── API pública ───────────────────────────────────────────────────────

    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return
        colorPrincipal = colorVibrante
        colorFondo     = colorOscuro
        shaderSucio    = true   // next onDraw rebuilds the shader
        invalidate()
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        iniciarAnimador()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        animator = null
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) animator?.resume() else animator?.pause()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        anchura = w.toFloat()
        altura  = h.toFloat()
        radio   = maxOf(anchura, altura) * 1.2f
        // El radio cambió → el gradient existente ya no es válido
        shaderSucio = true
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        if (anchura == 0f) return

        // FIX #3 — Solo reconstruir el gradient si los colores o tamaño cambiaron
        if (shaderSucio) buildShader()

        // Calcular la posición del centro para este frame
        val rad = Math.toRadians(anguloActual.toDouble())
        val cx  = anchura / 2f + (cos(rad) * (anchura / 2.5f)).toFloat()
        val cy  = altura  / 2f + (sin(rad) * (altura  / 3.0f)).toFloat()

        // FIX #3 — Mover el gradient con Matrix: O(1), cero alloc, cero new RadialGradient
        shaderMatrix.setTranslate(cx, cy)
        gradientCache?.setLocalMatrix(shaderMatrix)

        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    // ── Privado ───────────────────────────────────────────────────────────

    /**
     * Construye el RadialGradient con centro en (0, 0).
     * La traslación al centro real se aplica en onDraw vía shaderMatrix.
     *
     * Solo se llama cuando shaderSucio == true (cambio de color o tamaño).
     */
    private fun buildShader() {
        gradientCache = RadialGradient(
            0f, 0f, radio,
            intArrayOf(colorPrincipal, colorFondo, Color.BLACK),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.shader = gradientCache
        shaderSucio  = false
    }

    private fun iniciarAnimador() {
        animator?.cancel()
        var ultimoFrameMs = 0L
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration     = 20_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val ahora = System.currentTimeMillis()
                if (ahora - ultimoFrameMs >= MS_POR_FRAME) {
                    ultimoFrameMs = ahora
                    anguloActual  = anim.animatedValue as Float
                    postInvalidateOnAnimation()
                }
            }
            start()
        }
    }
}