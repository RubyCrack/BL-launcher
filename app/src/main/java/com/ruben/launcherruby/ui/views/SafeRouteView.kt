package com.ruben.launcherruby.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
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
    private var compact = false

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

    fun setData(
        radarTitle: String?,
        radarDistance: String?,
        radarAhead: Boolean,
        canLogActive: Boolean
    ) {
        this.hasRadar = radarDistance != null
        this.radarTitle = radarTitle ?: "Sin radares"
        this.radarDistance = radarDistance ?: "--"
        this.radarAhead = radarAhead
        this.canLogActive = canLogActive
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        density = resources.displayMetrics.density
        compact = h < 170f * density
        paintTitle.textSize = if (compact) 11f * density else 14f * density
        paintValue.textSize = if (compact) 30f * density else 46f * density
        paintSub.textSize = if (compact) 11f * density else 14f * density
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

        drawBadge(canvas, cx, h - 28f * d)
    }

    private fun drawBadge(canvas: Canvas, centerX: Float, centerY: Float) {
        val d = density
        val text = if (canLogActive) "CAN LOG  REC" else "CAN LOG  OFF"
        paintBadge.color = if (canLogActive) COLOR_ACTIVE else COLOR_IDLE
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
        canvas.drawText(text, centerX, centerY + 5f * d, paintSub)
    }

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
    }
}
