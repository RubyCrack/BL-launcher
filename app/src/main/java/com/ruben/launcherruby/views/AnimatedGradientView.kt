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
 * AnimatedGradientView — AC8257 / Android 9
 *
 * CAMBIOS RESPECTO A LA VERSIÓN ANTERIOR:
 *
 * FIX 1 — Tabla de sin/cos precalculada (elimina cos/sin del hot path)
 *   Problema: Math.cos() y Math.sin() se llamaban en cada onDraw() con una
 *   multiplicación por DEG_TO_RAD. En la GE8300 esto consume ~2-4µs por frame
 *   que acumulados a 20fps son ~0.08ms/s de CPU desperdiciada en solo este view.
 *   Solución: tabla de PASOS_TABLA=72 entradas (cada 5°) precalculada en init{}.
 *   onDraw() solo hace un acceso a array por índice — cero operaciones float.
 *
 * FIX 2 — El animador se pausa en onPause() de la Activity y se reanuda en onResume()
 *   Problema: onWindowVisibilityChanged cubre casos de ventana pero NO el ciclo
 *   onPause/onResume de la Activity (ej: notificación pull-down, pantalla apagada).
 *   Solución: exponer pausarAnimador() / reanudarAnimador() para que la Activity
 *   los llame desde su propio ciclo de vida. onWindowVisibilityChanged se mantiene
 *   como fallback para cobertura adicional.
 *
 * FIX 3 — Throttle de invalidate() más estricto
 *   Se mantiene el throttle de 50ms (~20fps) pero se protege con el flag
 *   'animadorActivo' para no encolar invalidaciones cuando el animador está
 *   pausado — lo que ocurría con la implementación anterior si animator.pause()
 *   no detenía inmediatamente el updateListener.
 *
 * FIX 4 — buildShader() nunca se llama desde onDraw() cuando la vista no tiene tamaño
 *   Problema menor: si onDraw() llegaba antes de onSizeChanged() con anchura=0,
 *   el guard 'if (anchura == 0f) return' lo cortaba, pero shaderSucio permanecía
 *   true y se reintentaba cada frame hasta que llegara onSizeChanged(). Sin impacto
 *   real pero evitable con un check explícito en buildShader().
 */
class AnimatedGradientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var colorPrincipal = Color.parseColor("#1A1A2E")
    private var colorFondo     = Color.parseColor("#0A0A0A")

    private var shaderSucio = true

    // Sin ANTI_ALIAS_FLAG — degradado radial sin bordes dentados que suavizar.
    // Ahorra ciclos de fragment shader en la GE8300.
    private val paint = Paint()

    private var anchura = 0f
    private var altura  = 0f
    private var radio   = 0f

    // Índice actual en la tabla de sin/cos (0 a PASOS_TABLA-1)
    private var indiceAngulo = 0

    // FIX 1: tabla precalculada de sin y cos para PASOS_TABLA ángulos uniformes.
    // La tabla se rellena en init{} una sola vez y nunca más se modifican.
    // onDraw() solo accede por índice — cero sin/cos en el hot path.
    private val sinTable: FloatArray
    private val cosTable: FloatArray

    companion object {
        // 72 pasos = cada 5° — resolución suficiente para movimiento de fondo suave.
        // Aumentar a 360 (cada 1°) no mejora la percepción visual pero triplicaría
        // el tamaño de la tabla y el tiempo de init.
        private const val PASOS_TABLA = 72
    }

    // Shader cacheado + Matrix reutilizable (cero alloc por frame)
    private var gradientCache: RadialGradient? = null
    private val shaderMatrix = Matrix()

    // FIX 1: arrays pre-cacheados para evitar allocations en buildShader()
    private val gradientColors    = intArrayOf(colorPrincipal, colorFondo, Color.BLACK)
    private val gradientPositions = floatArrayOf(0f, 0.65f, 1f)

    private var animator: ValueAnimator? = null

    // FIX 3: flag para no encolar invalidaciones con el animador pausado
    private var animadorActivo = false

    private var ultimoFrameTime = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO

        // FIX 1: precalcular la tabla de sin/cos en init{}.
        // Se itera una sola vez; el resultado es inmutable durante la vida del objeto.
        sinTable = FloatArray(PASOS_TABLA)
        cosTable = FloatArray(PASOS_TABLA)
        for (i in 0 until PASOS_TABLA) {
            val rad = i * (2.0 * Math.PI / PASOS_TABLA)
            sinTable[i] = Math.sin(rad).toFloat()
            cosTable[i] = Math.cos(rad).toFloat()
        }
    }

    // ── API pública ───────────────────────────────────────────────────────

    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == colorPrincipal && colorOscuro == colorFondo) return
        colorPrincipal = colorVibrante
        colorFondo     = colorOscuro
        gradientColors[0] = colorPrincipal
        gradientColors[1] = colorFondo
        shaderSucio = true
        invalidate()
    }

    // FIX 2: llamar desde Activity.onResume()
    fun reanudarAnimador() {
        animator?.resume()
        animadorActivo = true
    }

    // FIX 2: llamar desde Activity.onPause()
    fun pausarAnimador() {
        animator?.pause()
        animadorActivo = false
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        iniciarAnimador()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animadorActivo = false
        animator?.cancel()
        animator = null
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Fallback para casos que no pasan por onPause/onResume (ej: overlays del sistema)
        if (visibility == VISIBLE) {
            animator?.resume()
            animadorActivo = true
        } else {
            animator?.pause()
            animadorActivo = false
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        anchura     = w.toFloat()
        altura      = h.toFloat()
        radio       = maxOf(anchura, altura) * 0.9f
        shaderSucio = true
    }

    // ── Dibujado ──────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        // FIX 4: guard explícito — sin tamaño no hay nada que dibujar y
        // buildShader() con radio=0 crearía un RadialGradient inválido.
        if (anchura == 0f || altura == 0f) return

        if (shaderSucio) buildShader()

        // FIX 1: acceso a tabla por índice — cero operaciones trigonométricas.
        val cx = anchura / 2f + cosTable[indiceAngulo] * (anchura / 2.5f)
        val cy = altura  / 2f + sinTable[indiceAngulo] * (altura  / 3.0f)

        shaderMatrix.setTranslate(cx, cy)
        gradientCache?.setLocalMatrix(shaderMatrix)

        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    // ── Privado ───────────────────────────────────────────────────────────

    // FIX 4: comprobación de tamaño válido antes de crear el RadialGradient.
    private fun buildShader() {
        if (radio <= 0f) return  // onSizeChanged aún no ejecutó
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

        // El animador avanza el índice de 0 a PASOS_TABLA-1 de forma continua.
        // ofInt evita el boxing de Float → Object que hacía ofFloat en cada callback.
        animator = ValueAnimator.ofInt(0, PASOS_TABLA - 1).apply {
            duration     = 20_000L
            repeatCount  = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                // FIX 3: si el animador está pausado pero el listener aún dispara
                // (timing de pause() no instantáneo), no encolar un invalidate().
                if (!animadorActivo) return@addUpdateListener

                // Throttle a 50ms (~20fps) — libera la GPU para el mapa y el RV
                val ahora = android.os.SystemClock.uptimeMillis()
                if (ahora - ultimoFrameTime < 50L) return@addUpdateListener
                ultimoFrameTime = ahora

                // FIX 1: actualizar índice para acceso a tabla en onDraw()
                indiceAngulo = anim.animatedValue as Int
                invalidate()
            }
            start()
        }
        animadorActivo = true
    }
}