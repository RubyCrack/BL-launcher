package com.ruben.launcherruby.ui.home.dashboard

import kotlin.math.pow
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class ClassicCompassContrastTest(
    private val theme: String,
    private val primary: Int,
    private val secondary: Int,
    private val accent: Int,
    private val enhanced: Boolean,
) {
    @Test fun allVisibleCompassTextHasFourPointFiveContrastAfterGlassAndAlpha() {
        val style = ClassicSpeedThemeStyleResolver.resolve(primary, secondary, accent)
        val glassTop = blend(accent, -1, .24f)
        var brightest = 0xff000000.toInt()
        // Independent endpoints bound every channel throughout both linear gradients.
        for (background in listOf(style.startColor, style.endColor)) {
            for (glass in listOf(glassTop to 0x48, accent to 0x0c)) {
                val surface = if (enhanced) composite(glass.first, glass.second, background) else background
                for (shift in listOf(0, 8, 16)) {
                    val channel = maxOf((brightest ushr shift) and 255, (surface ushr shift) and 255)
                    brightest = (brightest and (255 shl shift).inv()) or (channel shl shift)
                }
                for (delta in -90..90) {
                    val alpha = ClassicCompassTapeResolver.labelAlpha(delta.toFloat())
                    if (alpha == 0) continue
                    val ink = composite(style.compassTextColor, alpha, surface)
                    assertTrue("$theme/enhanced=$enhanced/delta=$delta", contrast(ink, surface) >= 4.5)
                }
            }
        }
        assertEquals(255, style.compassTextColor ushr 24)
        assertTrue("Entire gradient bound for $theme/enhanced=$enhanced", contrast(style.compassTextColor, brightest) >= 4.5)
    }

    private fun composite(fg: Int, alpha: Int, bg: Int): Int {
        var result = 0xff000000.toInt()
        for (shift in listOf(0, 8, 16)) {
            val channel = (((fg ushr shift) and 255) * alpha / 255.0 +
                ((bg ushr shift) and 255) * (1 - alpha / 255.0)).roundToInt()
            result = result or (channel shl shift)
        }
        return result
    }

    private fun blend(a: Int, b: Int, fraction: Float): Int {
        var result = 0xff000000.toInt()
        for (shift in listOf(0, 8, 16)) {
            result = result or ((((a ushr shift) and 255) * (1 - fraction) +
                ((b ushr shift) and 255) * fraction).toInt() shl shift)
        }
        return result
    }

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + .05) / (minOf(la, lb) + .05)
    }

    private fun luminance(color: Int): Double {
        fun linear(shift: Int): Double {
            val c = ((color ushr shift) and 255) / 255.0
            return if (c <= .04045) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
        }
        return .2126 * linear(16) + .7152 * linear(8) + .0722 * linear(0)
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}/enhanced={4}")
        fun palettes(): List<Array<Any>> = listOf(
            arrayOf<Any>("Light", 0xffe0e5ec.toInt(), -1, 0xff2962ff.toInt()),
            arrayOf<Any>("Dark", 0xff0a0a0a.toInt(), 0xff000000.toInt(), 0xffff3366.toInt()),
            arrayOf<Any>("Sky Glass", 0xff0a192f.toInt(), 0xff020c1b.toInt(), 0xff00e5ff.toInt()),
            arrayOf<Any>("Rose Dusk", 0xff2a0a18.toInt(), 0xff1a050f.toInt(), 0xffff2a75.toInt()),
            arrayOf<Any>("Arctic Drive", 0xff15232d.toInt(), 0xff0b131a.toInt(), 0xff33b5e5.toInt()),
            arrayOf<Any>("Emerald Night", 0xff05201a.toInt(), 0xff01100c.toInt(), 0xff00e676.toInt()),
            arrayOf<Any>("Midnight Drive", 0xff1e2124.toInt(), 0xff171a1d.toInt(), 0xffffab00.toInt()),
            arrayOf<Any>("Sport Red", 0xff240808.toInt(), 0xff120303.toInt(), 0xffff3b30.toInt()),
            arrayOf<Any>("Cyber Purple", 0xff1a0c2e.toInt(), 0xff0e051b.toInt(), 0xffaf52de.toInt()),
        ).flatMap { palette -> listOf(false, true).map { arrayOf(*palette, it) } }
    }
}
