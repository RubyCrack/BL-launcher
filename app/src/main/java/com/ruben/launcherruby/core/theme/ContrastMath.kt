package com.ruben.launcherruby.core.theme

/** Pure JVM WCAG relative-luminance and contrast helpers shared across UI policies. */
internal object ContrastMath {
    fun relativeLuminance(color: Int): Double =
        0.2126 * linearize(color ushr 16 and 0xFF) +
            0.7152 * linearize(color ushr 8 and 0xFF) +
            0.0722 * linearize(color and 0xFF)

    fun contrastRatio(firstColor: Int, secondColor: Int): Double {
        val first = relativeLuminance(firstColor)
        val second = relativeLuminance(secondColor)
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }

    private fun linearize(channel: Int): Double {
        val encoded = channel / 255.0
        return if (encoded <= 0.04045) {
            encoded / 12.92
        } else {
            Math.pow((encoded + 0.055) / 1.055, 2.4)
        }
    }
}
