package com.ruben.launcherruby.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * AnimatedGradientView optimizado para PowerVR GE8300 (AC8257).
 *
 * FIXES:
 *  - Animación pausada cuando la ventana no es visible (batería).
 *  - Shader reconstruido solo cuando el centro se mueve >4px o cambian colores.
 *  - Framerate limitado a ~30fps (suficiente para un fondo lento).
 *  - Radio y centro precalculados en onSizeChanged(), no en cada frame.
 */
class AnimatedGradientView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var colorPrincipal = Color.parseColor("#1A1A2E")
    private var colorFondo     = Color.parseColor("#0A0A0A")
    private var shaderSucio    = true

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var anchura = 0f
    private var altura  = 0f
    private var radio   = 0f

    private var anguloActual = 0f
    private var ultimoCentroX = -1f
    private var ultimoCentroY = -1f

    private var animator: ValueAnimator? = null
    private var ultimoFrameMs = 0L
    private val MS_POR_FRAME  = 33L  // ~30fps

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return
        colorPrincipal = colorVibrante
        colorFondo     = colorOscuro
        shaderSucio    = true
        invalidate()
    }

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
        anchura = w.toFloat(); altura = h.toFloat()
        radio   = maxOf(anchura, altura) * 1.2f
        shaderSucio = true
    }

    override fun onDraw(canvas: Canvas) {
        if (anchura == 0f) return
        val rad    = Math.toRadians(anguloActual.toDouble())
        val cx     = anchura / 2f + (cos(rad) * (anchura / 2.5f)).toFloat()
        val cy     = altura  / 2f + (sin(rad) * (altura  / 3.0f)).toFloat()

        if (shaderSucio || centroMovido(cx, cy)) {
            paint.shader = RadialGradient(
                cx, cy, radio,
                intArrayOf(colorPrincipal, colorFondo, Color.BLACK),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            ultimoCentroX = cx; ultimoCentroY = cy; shaderSucio = false
        }
        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    private fun centroMovido(x: Float, y: Float): Boolean {
        val dx = x - ultimoCentroX; val dy = y - ultimoCentroY
        return (dx * dx + dy * dy) > 16f
    }

    private fun iniciarAnimador() {
        animator?.cancel()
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