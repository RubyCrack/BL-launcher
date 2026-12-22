package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.common.MusicFrameCadence

/** Animated gradient with an independent canvas cadence or a cadence shared by the music panel.
 * Static presentations redraw when their palette or size changes.
 */
class AnimatedGradientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var sourcePrincipal = Color.parseColor("#1A1A2E")
    private var sourceFondo = Color.parseColor("#0A0A0A")
    private var colorIntensity = 1f
    private var maxColorChannel = 255
    private var colorPrincipal = sourcePrincipal
    private var colorFondo = sourceFondo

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
        private const val NORMAL_DURACION_MS = 30_000L
        private const val NORMAL_MID_STOP = 0.65f
        private const val MUSIC_PANEL_MID_STOP = 0.34f
        private val sinTable = FloatArray(TABLE_SIZE) { Math.sin(Math.toRadians(it.toDouble())).toFloat() }
        private val cosTable = FloatArray(TABLE_SIZE) { Math.cos(Math.toRadians(it.toDouble())).toFloat() }
    }

    // FIX-E (v5.0): fraccionAnimacion eliminada. indiceTabla se calcula directamente.
    private var indiceTabla  = 0
    private var matrizSucia  = true   // FIX-F (v5.0): dirty-flag para setLocalMatrix

    // FIX-RESUME (v5.4): fase acumulada que SOLO avanza mientras la animación está activa.
    // Antes la fase se derivaba del reloj absoluto (uptime % duración), que seguía corriendo
    // durante la pausa → al reanudar daba un salto a la posición "actual" en vez de continuar
    // desde donde se quedó. Ahora acumulamos delta-time real y al reanudar el primer tick no
    // cuenta el hueco de la pausa (ultimoTickMs == 0L), así continúa suave.
    private var faseMs       = 0f
    private var ultimoTickMs = 0L

    private val paint        = Paint()

    private val shaderMatrix = Matrix()
    private var cachedStaticShader: Shader? = null
    private var cachedAnimatedShader: Shader? = null

    private val gradientColors = IntArray(3)
    private val staticGradientColors = intArrayOf(colorPrincipal, colorFondo)
    private val gradientPositions = floatArrayOf(0f, NORMAL_MID_STOP, 1f)
    private var animadorActivo = false
    internal val isAnimating: Boolean get() = animadorActivo
    internal var onAnimationChanged: (() -> Unit)? = null
    private var canvasProfile: CanvasProfile? = null
    private var musicPanelPresentation = false
    private var staticPresentation = false

    private enum class CanvasProfile(
        val intervalMs: Long,
        val durationMs: Long,
        val middleStop: Float,
        val dimFactor: Float,
        val baseAmplitude: Float,
    ) {
        SOFT(90L, 16_000L, 0.44f, 0.42f, 0.84f),
        MEDIUM(66L, 12_000L, 0.32f, 0.55f, 0.72f),
        HIGH(50L, 9_000L, 0.24f, 0.68f, 0.62f),
    }

    private val animRunnable: Runnable = Runnable {
        if (!animadorActivo) return@Runnable
        if (!android.animation.ValueAnimator.areAnimatorsEnabled() ||
            !com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake) {
            recomputarAnimador()
            return@Runnable
        }

        val ahora = android.os.SystemClock.uptimeMillis()
        val durationMs = canvasProfile?.durationMs ?: NORMAL_DURACION_MS
        // dt = 0 en el primer tick tras (re)anudar → no se "salta" el tiempo de pausa.
        val dt = if (ultimoTickMs == 0L) 0L else ahora - ultimoTickMs
        ultimoTickMs = ahora
        faseMs = (faseMs + dt) % durationMs
        val fraccion = faseMs / durationMs
        val nuevaIndice = (fraccion * (TABLE_SIZE - 1)).toInt()

        if (nuevaIndice != indiceTabla) {
            indiceTabla = nuevaIndice
            matrizSucia = true
        }
        if (matrizSucia) invalidate()

        if (animadorActivo && !staticPresentation) {
            val interval = animationIntervalMs()
            val delay = if (musicPanelPresentation) MusicFrameCadence.delayMs(interval, ahora) else interval
            // A late tick skips a shared slot instead of drawing two frames back-to-back.
            postOnAnimationDelayed(animRunnable, if (delay < AnimatedGradientAnimationPolicy.MIN_FRAME_INTERVAL_MS) {
                delay + interval
            } else delay)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // ─────────────────────────────────────────────────────────────────────
    // API pública
    // ─────────────────────────────────────────────────────────────────────

    fun setColores(colorVibrante: Int, colorOscuro: Int) {
        if (colorVibrante == sourcePrincipal && colorOscuro == sourceFondo) return

        // FIX-L (v5.2): sin transición animada de shader.
        // La versión anterior reconstruía un RadialGradient durante 600ms de transición.
        // En una GE8300 es mejor aplicar el tema de golpe: cero churn de shaders.
        sourcePrincipal = colorVibrante
        sourceFondo = colorOscuro
        updateEffectiveColors()
    }

    /** Changes palette brightness without an extra translucent full-screen draw pass. */
    fun setColorIntensity(intensity: Float) {
        val normalized = intensity.coerceIn(0f, 1f)
        if (normalized == colorIntensity) return
        colorIntensity = normalized
        updateEffectiveColors()
    }

    /** Uses a broad, slowly turning linear wash for local music panels only. */
    fun setMusicPanelPresentation(enabled: Boolean) {
        if (musicPanelPresentation == enabled) return
        musicPanelPresentation = enabled
        cachedAnimatedShader = null
        if (animadorActivo) buildShader()
    }

    /** A static palette cannot be restarted by generic lifecycle or motion callbacks. */
    fun setStaticPresentation(enabled: Boolean) {
        if (staticPresentation == enabled) return
        staticPresentation = enabled
        recomputarAnimador()
    }

    /** Caps only configured palette colors; no extra scrim draw or per-frame work. */
    fun setMaxColorChannel(maximum: Int) {
        val normalized = maximum.coerceIn(0, 255)
        if (normalized == maxColorChannel) return
        maxColorChannel = normalized
        updateEffectiveColors()
    }

    private fun effectiveColor(source: Int): Int {
        val dimmed = ThemeManager.dimColor(source, colorIntensity)
        val peak = maxOf(Color.red(dimmed), Color.green(dimmed), Color.blue(dimmed))
        return if (peak > maxColorChannel) ThemeManager.dimColor(dimmed, maxColorChannel.toFloat() / peak)
            else dimmed
    }

    private fun updateEffectiveColors() {
        val principal = effectiveColor(sourcePrincipal)
        val fondo = effectiveColor(sourceFondo)
        if (principal == colorPrincipal && fondo == colorFondo) return
        colorPrincipal = principal
        colorFondo = fondo
        staticGradientColors[0] = colorPrincipal
        staticGradientColors[1] = colorFondo
        invalidateShaders()
        buildShader()
        invalidateStaticPresentation()
    }

    /** Applies mode and intensity together so a preference update builds at most one shader. */
    internal fun configureCanvas(enabled: Boolean, intensity: String) {
        val profile = when {
            !enabled -> null
            intensity.equals("soft", ignoreCase = true) -> CanvasProfile.SOFT
            intensity.equals("high", ignoreCase = true) -> CanvasProfile.HIGH
            else -> CanvasProfile.MEDIUM
        }
        if (canvasProfile == profile) return
        val modeChanged = (canvasProfile == null) != (profile == null)
        canvasProfile = profile
        cachedAnimatedShader = null
        if (modeChanged) actualizarOscilacion()
        if (animadorActivo) buildShader()
    }

    // Intención del controlador (Activity): si quiere que se anime (p. ej. música sonando).
    // La visibilidad/adjunto solo GATEAN la ejecución real, no la deciden. Antes
    // onWindowVisibilityChanged/onAttachedToWindow forzaban activo = visible, lo que
    // "resucitaba" la animación tras una pausa del controlador (música parada) en cuanto
    // cambiaba la visibilidad. Ahora una pausa es persistente: ahorra GPU de verdad.
    private var animadorDeseado = true

    fun reanudarAnimador() { animadorDeseado = true;  recomputarAnimador() }
    fun pausarAnimador()   { animadorDeseado = false; recomputarAnimador() }

    // ─────────────────────────────────────────────────────────────────────
    // Ciclo de vida
    // ─────────────────────────────────────────────────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        recomputarAnimador()
        if (paint.shader == null) buildShader()
    }

    override fun onDetachedFromWindow() {
        setAnimadorActivo(false, redraw = false)
        invalidateShaders()
        paint.shader = null
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        recomputarAnimador()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        recomputarAnimador()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        anchura = w.toFloat()
        altura  = h.toFloat()
        radio   = maxOf(anchura, altura) * 1.5f
        cx0     = anchura / 2f
        cy0     = altura  / 2f
        actualizarOscilacion()
        invalidateShaders()
        matrizSucia = true   // FIX-F (v5.0): geometría nueva → matriz inválida
        buildShader()
    }

    // ─────────────────────────────────────────────────────────────────────
    // Render
    // ─────────────────────────────────────────────────────────────────────

    override fun hasOverlappingRendering(): Boolean = false

    override fun onDraw(canvas: Canvas) {
        if (anchura == 0f || altura == 0f) return
        val shader = paint.shader
        if (shader == null) {
            canvas.drawColor(colorFondo)
            return
        }

        if (matrizSucia) {
            if (staticPresentation || !animadorActivo) {
                shaderMatrix.reset()
            } else {
                val sinPhase = sinTable[indiceTabla]
                val profile = canvasProfile
                val amp = if (profile == null) 1f else {
                    profile.baseAmplitude + (sinPhase + 1f) * 0.5f * (1f - profile.baseAmplitude)
                }
                if (musicPanelPresentation) {
                    val angle = sinPhase * if (profile != null) 4.5f * amp else 2.5f
                    shaderMatrix.setRotate(angle, cx0, cy0)
                } else {
                    val cx = cx0 + cosTable[indiceTabla] * oscX * amp
                    val cy = cy0 + sinPhase * oscY * amp
                    shaderMatrix.setTranslate(cx, cy)
                }
            }
            shader.setLocalMatrix(shaderMatrix)   // referencia directa, sin null-check inline
            matrizSucia = false
        }

        canvas.drawRect(0f, 0f, anchura, altura, paint)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers privados
    // ─────────────────────────────────────────────────────────────────────

    /** Estado efectivo = intención del controlador ∧ realmente visible y adjunto. */
    private fun recomputarAnimador() {
        setAnimadorActivo(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = animadorDeseado && !staticPresentation && android.animation.ValueAnimator.areAnimatorsEnabled() &&
                    com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake,
                attachedToWindow = isAttachedToWindow,
                windowVisible = windowVisibility == VISIBLE,
                viewVisible = isShown
            )
        )
    }

    private fun setAnimadorActivo(activo: Boolean, redraw: Boolean = true) {
        if (animadorActivo == activo) return
        animadorActivo = activo
        removeCallbacks(animRunnable)
        if (redraw) buildShader()
        if (activo) {
            ultimoTickMs = 0L   // primer tick sin salto: la fase continúa desde donde se pausó
            postOnAnimation(animRunnable)
        }
        if (redraw) invalidateStaticPresentation()
        onAnimationChanged?.invoke()
    }

    private fun invalidateStaticPresentation() {
        if (!animadorActivo && isAttachedToWindow && isShown && windowVisibility == VISIBLE) invalidate()
    }

    private fun animationIntervalMs(): Long = AnimatedGradientAnimationPolicy.frameIntervalMs(
        canvasMode = canvasProfile != null,
        canvasIntervalMs = canvasProfile?.intervalMs ?: 0L,
        musicPanelPresentation = musicPanelPresentation
    )

    private fun invalidateShaders() {
        cachedStaticShader = null
        cachedAnimatedShader = null
    }

    private fun buildShader() {
        if (radio <= 0f) return
        // Reuse cached static/animated shaders so pause/resume does not allocate new gradients.
        val newShader = if (staticPresentation || !animadorActivo) {
            cachedStaticShader ?: LinearGradient(0f, 0f, anchura, altura, staticGradientColors, null, Shader.TileMode.CLAMP)
                .also { cachedStaticShader = it }
        } else {
            cachedAnimatedShader ?: buildAnimatedShader().also { cachedAnimatedShader = it }
        }
        if (paint.shader !== newShader) {
            paint.shader = newShader
            matrizSucia = true
        }
    }

    private fun buildAnimatedShader(): Shader {
        gradientColors[0] = colorPrincipal
        gradientColors[1] = colorFondo
        gradientColors[2] = ThemeManager.dimColor(colorFondo, canvasProfile?.dimFactor ?: 0.2f)
        gradientPositions[1] = canvasProfile?.middleStop
            ?: if (musicPanelPresentation) MUSIC_PANEL_MID_STOP else NORMAL_MID_STOP
        return if (musicPanelPresentation) {
            LinearGradient(
                0f, altura * 0.46f, anchura, altura * 0.54f,
                gradientColors, gradientPositions, Shader.TileMode.CLAMP
            )
        } else {
            RadialGradient(0f, 0f, radio, gradientColors, gradientPositions, Shader.TileMode.CLAMP)
        }
    }

    private fun actualizarOscilacion() {
        oscX = anchura / if (canvasProfile != null) 1.45f else 2.2f
        oscY = altura  / if (canvasProfile != null) 1.55f else 2.5f
        matrizSucia = true
    }

}
