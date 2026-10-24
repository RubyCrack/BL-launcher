package com.ruben.launcherruby.ui.home.dashboard

data class ClassicSpeedometerTextSizes(
    val valuePx: Float,
    val unitPx: Float,
    val scalePx: Float,
    val compassPx: Float,
    val northPx: Float,
) {
    companion object {
        fun resolve(radiusPx: Float, density: Float, scaledDensity: Float): ClassicSpeedometerTextSizes {
            val radiusDp = radiusPx / density
            return ClassicSpeedometerTextSizes(
                valuePx = (radiusDp * .28f).coerceIn(40f, 64f) * scaledDensity,
                unitPx = (radiusDp * .085f).coerceIn(12f, 16f) * scaledDensity,
                scalePx = (radiusDp * .095f).coerceIn(12f, 18f) * scaledDensity,
                compassPx = (radiusDp * .052f).coerceIn(12f, 16f) * scaledDensity,
                northPx = (radiusDp * .065f).coerceIn(14f, 18f) * scaledDensity,
            )
        }
    }
}
