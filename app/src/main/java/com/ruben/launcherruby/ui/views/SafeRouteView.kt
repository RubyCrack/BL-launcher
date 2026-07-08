package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

class SafeRouteView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var radarTitle = "Sin radares"
    private var radarDistance = "--"
    private var radarAhead = false
    private var hasRadar = false
    private var canLogActive = false
    private var perfLogActive = false
    private var fpsLogActive = false
    private var logBadgeState = SafeRouteLogBadgeState.resolve(false, false, false)
    private var rangeKm = UNKNOWN_RANGE_KM
    private var rangeText = ""
    private var rangeTextWidth = 0f
    private var compact = false

    /**
     * Cuando es true, el toque solo alterna el registro (via [onLogBadgeClick]) si cae
     * sobre el badge LOG; el resto del panel se libera para que lo consuma el contenedor
     * (p. ej. el play/pause del cruise panel). Cuando es false se mantiene el gesto de
     * click en toda la vista (comportamiento actual del dashboard "card").
     */
    var badgeScopedLogToggle = false
    var onLogBadgeClick: (() -> Unit)? = null
    private var downInBadge = false

    private var density = resources.displayMetrics.density
    private var badgeHalfWidth = 50f * density
    private var badgeHalfHeight = 13f * density
    private var badgeRadius = 13f * density

    private val paintTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintValue = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }
    private val paintBadge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val paintRangeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = COLOR_SUB_DIM
    }
    private val paintRangeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = COLOR_RANGE
    }

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Modo por defecto (dashboard "card"): la vista entera es el objetivo de click.
        if (!badgeScopedLogToggle) return super.onTouchEvent(event)

        // Modo cruise panel: solo el badge alterna el registro; el resto pasa al contenedor.
        val bounds = SafeRouteBadgeBounds.resolve(
            width.toFloat(), height.toFloat(), density, compact,
            touchPadding = LOG_BADGE_TOUCH_PADDING_DP * density
        )
        return when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downInBadge = bounds.contains(event.x, event.y)
                downInBadge   // reclama el gesto solo si empezó en el badge
            }
            MotionEvent.ACTION_UP -> {
                val hit = downInBadge && bounds.contains(event.x, event.y)
                downInBadge = false
                if (hit) {
                    onLogBadgeClick?.invoke()
                    performClick()
                    true
                } else {
                    false
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                downInBadge = false
                false
            }
            else -> downInBadge
        }
    }

    fun setData(
        radarTitle: String?,
        radarDistance: String?,
        radarAhead: Boolean,
        canLogActive: Boolean,
        perfLogActive: Boolean = false,
        rangeKm: Int = UNKNOWN_RANGE_KM,
        fpsLogActive: Boolean = false
    ) {
        this.hasRadar = radarDistance != null
        this.radarTitle = radarTitle ?: "Sin radares"
        this.radarDistance = radarDistance ?: "--"
        this.radarAhead = radarAhead
        this.canLogActive = canLogActive
        this.perfLogActive = perfLogActive
        this.fpsLogActive = fpsLogActive
        this.logBadgeState = SafeRouteLogBadgeState.resolve(canLogActive, perfLogActive, fpsLogActive)
        this.rangeKm = rangeKm
        updateRangeText()
        updateContentDescription()
        invalidate()
    }

    private fun updateRangeText() {
        rangeText = if (hasValidRange()) "$rangeKm km" else ""
        rangeTextWidth = if (rangeText.isNotEmpty()) paintSub.measureText(rangeText) else 0f
    }

    private fun updateContentDescription() {
        val rangeText = if (hasValidRange()) " Autonomía $rangeKm kilómetros." else ""
        contentDescription =
            "Ruta segura.$rangeText ${logBadgeState.description}. Toca para ${logBadgeState.actionDescription}."
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        density = resources.displayMetrics.density
        compact = h < 170f * density
        paintTitle.textSize = if (compact) 11f * density else 14f * density
        paintValue.textSize = if (compact) 30f * density else 46f * density
        paintSub.textSize = if (compact) 11f * density else 14f * density
        paintRangeStroke.strokeWidth = if (compact) 1.2f * density else 1.4f * density
        updateRangeText()
        badgeHalfWidth = if (compact) 50f * density else 64f * density
        badgeHalfHeight = if (compact) 13f * density else 15f * density
        badgeRadius = if (compact) 13f * density else 15f * density
    }

    override fun onDraw(canvas: Canvas) {
        if (compact) drawCompact(canvas) else drawLarge(canvas)
    }

    private fun drawCompact(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = density
        val cx = w * 0.42f          // bloque de radar centrado en el espacio que dejó la brújula
        val centerY = h * 0.56f

        canvas.drawText("RUTA SEGURA", cx, 22f * d, paintTitle)

        if (hasRadar) {
            paintValue.color = if (radarAhead) COLOR_AHEAD else Color.WHITE
            canvas.drawText(radarDistance, cx, centerY, paintValue)
            paintValue.color = Color.WHITE

            paintSub.color = if (radarAhead) COLOR_AHEAD else COLOR_SUB
            canvas.drawText(if (radarAhead) "▲ DELANTE" else "CERCANO", cx, centerY + 15f * d, paintSub)

            paintSub.color = COLOR_SUB_DIM
            canvas.drawText(ellipsize(radarTitle, paintSub, w * 0.62f), cx, centerY + 29f * d, paintSub)
        } else {
            paintValue.color = COLOR_SUB
            canvas.drawText("Vía libre", cx, centerY, paintValue)
            paintValue.color = Color.WHITE
        }

        drawBadge(canvas, w * 0.80f, centerY - 2f * d)
        drawRange(canvas, w * 0.80f, centerY + 28f * d)
    }

    private fun drawLarge(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = density
        val cx = w * 0.5f

        canvas.drawText("RUTA SEGURA", cx, 42f * d, paintTitle)

        if (hasRadar) {
            paintSub.color = if (radarAhead) COLOR_AHEAD else COLOR_SUB
            canvas.drawText(if (radarAhead) "▲ RADAR DELANTE" else "RADAR CERCANO", cx, h * 0.40f, paintSub)

            paintValue.color = if (radarAhead) COLOR_AHEAD else Color.WHITE
            canvas.drawText(radarDistance, cx, h * 0.56f, paintValue)

            paintSub.color = COLOR_SUB_DIM
            canvas.drawText(ellipsize(radarTitle, paintSub, w * 0.82f), cx, h * 0.56f + 24f * d, paintSub)
        } else {
            paintValue.color = COLOR_SUB
            canvas.drawText("Vía libre", cx, h * 0.52f, paintValue)
            paintValue.color = Color.WHITE
        }

        drawRange(canvas, cx, h - 64f * d)
        drawBadge(canvas, cx, h - 28f * d)
    }

    private fun drawRange(canvas: Canvas, centerX: Float, centerY: Float) {
        if (!hasValidRange()) return
        val d = density
        val batteryWidth = if (compact) 28f * d else 34f * d
        val batteryHeight = if (compact) 13f * d else 15f * d
        val capWidth = 3f * d
        val gap = 7f * d
        val totalWidth = batteryWidth + capWidth + gap + rangeTextWidth
        val left = centerX - totalWidth / 2f
        val top = centerY - batteryHeight / 2f
        val right = left + batteryWidth
        val bottom = top + batteryHeight
        val fillInset = 3f * d
        val fillLevel = (rangeKm / RANGE_VISUAL_FULL_KM).coerceIn(RANGE_VISUAL_MIN_FILL, 1f)

        paintRangeStroke.color = COLOR_SUB_DIM
        canvas.drawRoundRect(left, top, right, bottom, 4f * d, 4f * d, paintRangeStroke)
        canvas.drawRoundRect(
            right + 1f * d,
            centerY - 4f * d,
            right + capWidth,
            centerY + 4f * d,
            2f * d,
            2f * d,
            paintRangeStroke
        )

        paintRangeFill.color = when {
            rangeKm <= RANGE_WARNING_KM -> COLOR_IDLE
            else -> COLOR_RANGE
        }
        canvas.drawRoundRect(
            left + fillInset,
            top + fillInset,
            left + fillInset + (batteryWidth - fillInset * 2f) * fillLevel,
            bottom - fillInset,
            2f * d,
            2f * d,
            paintRangeFill
        )

        paintSub.color = Color.WHITE
        canvas.drawText(rangeText, right + capWidth + gap + rangeTextWidth / 2f, centerY + 5f * d, paintSub)
    }

    private fun drawBadge(canvas: Canvas, centerX: Float, centerY: Float) {
        val d = density
        // Tres estados para distinguir el log de rendimiento del de CAN (PROPUESTA_CODEX §2):
        //  - PERF activo (verde): la grabación de rendimiento está corriendo.
        //  - solo CAN activo (ámbar): el CAN autoarrancó pero PERF aún no se ha iniciado.
        //  - nada (naranja): ningún registro activo.
        paintBadge.color = when (logBadgeState.tone) {
            SafeRouteLogBadgeState.Tone.Active -> COLOR_ACTIVE
            SafeRouteLogBadgeState.Tone.Can -> COLOR_AHEAD
            SafeRouteLogBadgeState.Tone.Idle -> COLOR_IDLE
        }
        canvas.drawRoundRect(
            centerX - badgeHalfWidth,
            centerY - badgeHalfHeight,
            centerX + badgeHalfWidth,
            centerY + badgeHalfHeight,
            badgeRadius,
            badgeRadius,
            paintBadge
        )
        paintSub.color = Color.WHITE
        canvas.drawText(logBadgeState.label, centerX, centerY + 5f * d, paintSub)
    }

    private fun hasValidRange(): Boolean =
        rangeKm in RANGE_MIN_KM..RANGE_MAX_KM

    /** Elipsis manual a ancho disponible: evita que un nombre largo se corte en seco. */
    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val puntos = "…"
        val anchoPuntos = paint.measureText(puntos)
        var fin = text.length
        while (fin > 0 && paint.measureText(text, 0, fin) + anchoPuntos > maxWidth) fin--
        return text.substring(0, fin) + puntos
    }

    private companion object {
        private const val COLOR_SUB = 0xB3FFFFFF.toInt()      // 70% — contraste para sol
        private const val COLOR_SUB_DIM = 0x88FFFFFF.toInt()  // 53% — nombre del radar, secundario
        private const val COLOR_ACTIVE = 0xFF4CAF50.toInt()
        private const val COLOR_IDLE = 0xFFFF7043.toInt()
        private const val COLOR_AHEAD = 0xFFFFA726.toInt()    // ámbar: radar en tu camino
        private const val COLOR_RANGE = 0xFF64D2FF.toInt()
        private const val LOG_BADGE_TOUCH_PADDING_DP = 10f  // agranda el objetivo táctil del badge
        private const val UNKNOWN_RANGE_KM = Int.MIN_VALUE
        private const val RANGE_MIN_KM = 0
        private const val RANGE_MAX_KM = 2_000
        private const val RANGE_WARNING_KM = 80
        private const val RANGE_VISUAL_FULL_KM = 1_000f
        private const val RANGE_VISUAL_MIN_FILL = 0.08f
    }
}
