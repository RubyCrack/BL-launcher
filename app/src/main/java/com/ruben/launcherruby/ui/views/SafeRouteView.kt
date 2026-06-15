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

    private var headingLabel = "--"
    private var headingDegreesText = "--°"
    private var headingDegreesValue = 0f
    private var hasHeading = false
    private var radarTitle = "Sin radares"
    private var radarDistance = "--"
    private var radarAhead = false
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
    private val paintCompassStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = COLOR_TRACK
    }
    private val paintCompassNeedle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val paintCompassText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = COLOR_SUB
        typeface = Typeface.DEFAULT_BOLD
    }

    fun setData(
        headingLabel: String,
        headingDegrees: Float?,
        hasHeading: Boolean,
        radarTitle: String?,
        radarDistance: String?,
        radarAhead: Boolean,
        canLogActive: Boolean
    ) {
        this.headingLabel = if (hasHeading) headingLabel else "--"
        headingDegreesText = headingDegrees?.let { "${it.toInt()}°" } ?: "--°"
        headingDegreesValue = headingDegrees ?: 0f
        this.hasHeading = hasHeading && headingDegrees != null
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
        paintValue.textSize = if (compact) 24f * density else 38f * density
        paintSub.textSize = if (compact) 10f * density else 13f * density
        paintCompassStroke.strokeWidth = if (compact) 1.5f * density else 2f * density
        paintCompassNeedle.strokeWidth = if (compact) 2.4f * density else 3.4f * density
        paintCompassText.textSize = if (compact) 8.5f * density else 12f * density
        badgeHalfWidth = if (compact) 50f * density else 64f * density
        badgeHalfHeight = if (compact) 13f * density else 15f * density
        badgeRadius = if (compact) 13f * density else 15f * density
    }

    override fun onDraw(canvas: Canvas) {
        if (compact) {
            drawCompact(canvas)
        } else {
            drawLarge(canvas)
        }
    }

    private fun drawCompact(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = density
        val centerY = h * 0.58f

        canvas.drawText("RUTA SEGURA", w * 0.5f, 23f * d, paintTitle)
        drawCompass(canvas, w * 0.18f, centerY - 3f * d, 30f * d)

        val radarLabel = if (radarAhead) "DELANTE" else "CERCANO"
        canvas.drawText(radarDistance, w * 0.50f, centerY, paintValue)
        canvas.drawText(radarLabel, w * 0.50f, centerY + 14f * d, paintSub)

        drawBadge(canvas, w * 0.78f, centerY - 3f * d)
    }

    private fun drawLarge(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = density
        val centerX = w * 0.5f

        canvas.drawText("RUTA SEGURA", centerX, 42f * d, paintTitle)
        drawCompass(canvas, centerX, h * 0.30f, 58f * d)

        val radarLabel = if (radarAhead) "RADAR DELANTE" else "RADAR CERCANO"
        canvas.drawText(radarLabel, centerX, h * 0.58f, paintSub)
        canvas.drawText(radarDistance, centerX, h * 0.70f, paintValue)
        canvas.drawText(radarTitle, centerX, h * 0.70f + 22f * d, paintSub)

        drawBadge(canvas, centerX, h - 28f * d)
    }

    private fun drawCompass(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val d = density
        paintCompassStroke.alpha = if (hasHeading) 180 else 80
        paintCompassNeedle.alpha = if (hasHeading) 235 else 80
        paintCompassText.alpha = if (hasHeading) 210 else 90

        canvas.drawCircle(cx, cy, radius, paintCompassStroke)
        canvas.drawText("N", cx, cy - radius + 9f * d, paintCompassText)
        canvas.drawText("S", cx, cy + radius - 3f * d, paintCompassText)
        canvas.drawText("E", cx + radius - 7f * d, cy + 4f * d, paintCompassText)
        canvas.drawText("O", cx - radius + 7f * d, cy + 4f * d, paintCompassText)

        canvas.save()
        canvas.rotate(headingDegreesValue, cx, cy)
        canvas.drawLine(cx, cy + radius * 0.48f, cx, cy - radius * 0.62f, paintCompassNeedle)
        canvas.drawCircle(cx, cy, 2.8f * d, paintCompassNeedle)
        canvas.restore()

        canvas.drawText(headingDegreesText, cx, cy - radius - 6f * d, paintSub)
        canvas.drawText(headingLabel, cx, cy + radius + 13f * d, paintSub)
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
        canvas.drawText(text, centerX, centerY + 5f * d, paintSub)
    }

    private companion object {
        private const val COLOR_TRACK = 0x30FFFFFF
        private const val COLOR_SUB = 0x88FFFFFF.toInt()
        private const val COLOR_ACTIVE = 0xFF4CAF50.toInt()
        private const val COLOR_IDLE = 0xFFFF7043.toInt()
    }
}
