package com.ruben.launcherruby.ui.views

/**
 * Rectángulo (centro + semiejes) del badge LOG dentro del SafeRouteView, en px.
 *
 * Aísla la geometría del badge para poder hacer hit-test del toque sin depender del
 * framework Android. En el cruise panel del dashboard "performance" el toque sobre el
 * badge alterna el registro CAN, mientras que el resto del panel se libera para el
 * play/pause de la música. Las mismas constantes que usa [SafeRouteView.drawBadge] /
 * [SafeRouteView.onSizeChanged] se replican aquí.
 */
internal data class SafeRouteBadgeBounds(
    val centerX: Float,
    val centerY: Float,
    val halfWidth: Float,
    val halfHeight: Float
) {
    fun contains(x: Float, y: Float): Boolean =
        x >= centerX - halfWidth && x <= centerX + halfWidth &&
            y >= centerY - halfHeight && y <= centerY + halfHeight

    companion object {
        fun resolve(
            width: Float,
            height: Float,
            density: Float,
            compact: Boolean,
            touchPadding: Float = 0f
        ): SafeRouteBadgeBounds {
            val halfWidth = (if (compact) 44f else 66f) * density + touchPadding
            val halfHeight = (if (compact) 10f else 14f) * density + touchPadding
            return if (compact) {
                // drawCompact: drawBadge(canvas, w * 0.80f, centerY - 2f * d), centerY = h * 0.56f
                SafeRouteBadgeBounds(width * 0.80f, height * 0.56f - 2f * density, halfWidth, halfHeight)
            } else {
                // drawLarge: drawBadge(canvas, cx = w * 0.5f, h - (30f * density).coerceAtMost(height * 0.18f))
                val badgeY = height - (30f * density).coerceAtMost(height * 0.18f)
                SafeRouteBadgeBounds(width * 0.5f, badgeY, halfWidth, halfHeight)
            }
        }
    }
}
