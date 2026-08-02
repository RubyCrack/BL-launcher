package com.ruben.launcherruby.ui.home.dashboard

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicSpeedometerViewContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt"
    ).readText()

    @Test
    fun drawPathReusesAllocatedObjects() {
        val onDraw = source.substringAfter("override fun onDraw")
            .substringBefore("override fun onSizeChanged")

        listOf("Paint(", "Path(", "RectF(", "String.format(").forEach {
            assertFalse("onDraw allocates $it", onDraw.contains(it))
        }

        assertTrue(source.contains("class ClassicSpeedometerView"))
        assertTrue(source.contains("fun setSpeed(speedKmh: Int?)"))
        assertFalse(source.contains("ValueAnimator.INFINITE"))
    }

    @Test
    fun accentColorUpdateIsPublicAndDirtyChecked() {
        val setter = source.substringAfter("fun setAccentColor(color: Int)")
            .substringBefore("override fun onDraw")

        assertTrue(source.contains("fun setAccentColor(color: Int)"))
        assertTrue(setter.contains("if (color == accentColor) return"))
        assertTrue(setter.contains("needlePaint.color = color"))
        assertTrue(setter.contains("invalidate()"))
    }

    @Test
    fun speedChangesRefreshAccessibilityDescription() {
        val setter = source.substringAfter("fun setSpeed(speedKmh: Int?)")
            .substringBefore("fun setAccentColor")

        assertTrue(setter.contains("updateAccessibilityDescription(next)"))
        assertTrue(source.contains("R.string.classic_speedometer_no_data"))
        assertTrue(source.contains("R.string.classic_speedometer_value"))
    }

    @Test
    fun dialUsesLowerCenterForAVisibleUpperSemicircle() {
        val sizeChanged = source.substringAfter("override fun onSizeChanged")
            .substringBefore("private fun drawNeedle")

        assertTrue(source.contains("private const val ARC_START_DEGREES = 180f"))
        assertTrue(source.contains("private const val ARC_SWEEP_DEGREES = 180f"))
        assertTrue(source.contains("private const val TICK_COUNT = 19"))
        assertTrue(sizeChanged.contains("centerY = paddingTop + contentHeight -"))
        assertTrue(sizeChanged.contains("DIAL_BOTTOM_INSET_FRACTION"))
        assertFalse(sizeChanged.contains("DIAL_TOP_INSET_FRACTION"))
        assertTrue(source.contains("VALUE_CENTER_FRACTION = -"))
        assertTrue(source.contains("UNIT_CENTER_FRACTION = -"))
    }
}
