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

class AnimatedGradientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var colorPrincipal = Color.parseColor("#1A1A2E")
    private var colorFondo     = Color.parseColor("#0A0A0A")

    // shaderSucio = true → buildShader() en el próximo onDraw
    private var shaderSucio = true

    // Desactivar ANTI_ALIAS_FLAG para el fondo degradado ahorra ciclos de fragment shader 
    // en la PowerVR GE8300. En un degradado radial no hay bordes dentados que suavizar.
    private val paint = Paint()

    private var anchura = 0f
    private var altura  = 0f
    private var radio   = 0f

    private var anguloActual = 0f

    // Shader cacheado + Matrix reutilizable (cero alloc por frame)
    private var gradientCache: RadialGradient? = null
    private val shaderMatrix = Matrix()

    private var animator: ValueAnimator? = null

    companion object {
        // FIX v2.2: constante precalculada para evitar la llamada a Math.toRadians()
        // en cada frame. π/180 es el factor de conversión grados→radianes.
        private const val DEG_TO_RAD = Math.PI / 180.0
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // ── API pública ───────────────────────────────────────────────────────

    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return
        colorPrincipal = colorVibrante
        colorFondo     = colorOscuro
        shaderSucio    = true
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
        // Reducir radio al 90% para aliviar el fill-rate de la GPU
        radio   = maxOf(anchura, altura) * 0.9f
        shaderSucio = true
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        if (anchura == 0f) return

        if (shaderSucio) buildShader()

        // FIX v2.2: multiplicación directa por DEG_TO_RAD en lugar de
        // Math.toRadians() para evitar la llamada estática en cada frame.
        val rad = anguloActual * DEG_TO_RAD
        val cx  = anchura / 2f + (cos(rad) * (anchura / 2.5f)).toFloat()
        val cy  = altura  / 2f + (sin(rad) * (altura  / 3.0f)).toFloat()

        shaderMatrix.setTranslate(cx, cy)
        gradientCache?.setLocalMatrix(shaderMatrix)

        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    // ── Privado ───────────────────────────────────────────────────────────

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
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration     = 20_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                anguloActual = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}